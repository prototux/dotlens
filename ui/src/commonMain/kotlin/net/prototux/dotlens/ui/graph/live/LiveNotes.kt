package net.prototux.dotlens.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import net.prototux.dotlens.core.features.notes.SendOutcome
import net.prototux.dotlens.core.features.notes.UnsyncedNotes
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.notes.Note
import net.prototux.dotlens.core.providers.notes.NoteWrite
import net.prototux.dotlens.ui.graph.ConflictChoice
import net.prototux.dotlens.ui.graph.FolderPick
import net.prototux.dotlens.ui.graph.Loaded
import net.prototux.dotlens.ui.graph.NoteConflict
import net.prototux.dotlens.ui.graph.NoteDraft
import net.prototux.dotlens.ui.graph.NoteSummary
import net.prototux.dotlens.ui.graph.NotesBackend
import net.prototux.dotlens.ui.graph.Outcome
import net.prototux.dotlens.ui.graph.UnsyncedChoice
import net.prototux.dotlens.ui.graph.UnsyncedNote
import net.prototux.dotlens.ui.model.CalDavAccount
import net.prototux.dotlens.ui.model.NotesBackendId
import net.prototux.dotlens.core.features.notes.UnsyncedChoice as QueueChoice
import net.prototux.dotlens.core.providers.notes.NotesBackend as UserNotes

/**
 * The Notes screen on the user's notes back-end (`[notes]`, through [backend]) and the "Not synced" list
 * ([queue], D40). A phone edit that meets a newer copy on the back-end becomes a [NoteConflict] the user settles;
 * a new note the back-end refuses is kept on this device in [queue], like a refused voice draft.
 */
class LiveNotes(
    private val backend: suspend () -> UserNotes?,
    private val queue: UnsyncedNotes,
    buildProblem: StateFlow<String?>,
    override val backends: Set<NotesBackendId>,
    scope: CoroutineScope,
    private val folderPicker: suspend () -> Loaded<FolderPick> = { Loaded.Failed(Outcome.Unsupported(NO_PICKER)) },
    private val sessions: StateFlow<GlassesSession?> = MutableStateFlow(null),
) : NotesBackend {
    @OptIn(ExperimentalCoroutinesApi::class)
    override val dictation: StateFlow<String?> = sessions
        .flatMapLatest { it?.apps?.quickNotes?.dictation ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    override suspend fun startDictation(): Outcome =
        if (sessions.value?.apps?.quickNotes?.startDictation() == true) Outcome.Ok() else Outcome.Failed("The glasses are not connected")

    override suspend fun finishDictation(): Outcome =
        if (sessions.value?.apps?.quickNotes?.finishDictation() == true) Outcome.Ok() else Outcome.Failed("No note is being dictated")

    private val stored = MutableStateFlow<List<Note>>(emptyList())

    /** Phone edits the back-end refused as stale, by note id, with the back-end's copy (null: deleted there). */
    private val stale = MutableStateFlow<Map<String, Pair<NoteDraft, Note?>>>(emptyMap())
    private val lastProblem = MutableStateFlow<String?>(null)

    override val notes: StateFlow<List<NoteSummary>> = stored
        .map { list -> list.sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.modified }).map { it.summary() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val conflicts: StateFlow<List<NoteConflict>> = stale
        .map { m -> m.map { (id, p) -> NoteConflict(id, p.first.title, p.first.text, p.second?.body.orEmpty(), null, p.second?.modified) } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val problem: StateFlow<String?> =
        combine(lastProblem, buildProblem) { mine, build -> mine ?: build }.stateIn(scope, SharingStarted.Eagerly, null)

    override val unsynced: StateFlow<List<UnsyncedNote>> = queue.entries
        .map { list -> list.map { UnsyncedNote(it.id.toString(), it.title, it.body, it.queuedAt, it.reason, it.attempts, it.conflict?.body) } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override suspend fun refresh(): Outcome {
        val b = open() ?: return failed(NOT_SET_UP)
        queue.refresh()
        return when (val r = b.list()) {
            is ProviderResult.Ok -> Outcome.Ok().also { stored.value = r.value; lastProblem.value = null }
            is ProviderResult.Failed -> failed("${b.name}: ${r.error.message}")
        }
    }

    override suspend fun sendAgain(id: String): Outcome {
        val key = id.toLongOrNull() ?: return unknown(id)
        return queue.sendAgain(key).toOutcome()
    }

    override suspend fun choose(id: String, choice: UnsyncedChoice): Outcome {
        val key = id.toLongOrNull() ?: return unknown(id)
        val outcome = queue.choose(key, QueueChoice.valueOf(choice.name)) ?: return Outcome.Ok()
        return outcome.toOutcome()
    }

    override suspend fun note(id: String): Loaded<NoteDraft> {
        val n = find(id) ?: return Loaded.Failed(unknown(id))
        return Loaded.Ok(NoteDraft(n.id, n.title, n.body, n.pinned))
    }

    override suspend fun save(note: NoteDraft): Outcome {
        val b = open() ?: return failed(NOT_SET_UP)
        val id = note.id
        if (id == null) {
            return when (val w = b.create(note.title, note.text, note.pinned)) {
                is NoteWrite.Failed -> {
                    // D40: a note the back-end refuses is never dropped; it waits under "Not synced". That is
                    // the note saved (Ok, so the editor closes): a second Save would queue a second copy.
                    queue.keep(note.title, note.text, b.name, w.error.message)
                    Outcome.Ok("${b.name} refused the note (${w.error.message}); it is kept on this device under Not synced")
                }
                else -> written(w, note)
            }
        }
        val base = find(id) ?: return unknown(id)
        return written(b.update(base, note.title, note.text, note.pinned), note)
    }

    override suspend fun delete(id: String): Outcome {
        val b = open() ?: return failed(NOT_SET_UP)
        val base = find(id) ?: return unknown(id)
        return when (val w = b.delete(base)) {
            is NoteWrite.Saved -> Outcome.Ok().also { stored.update { list -> list.filterNot { it.id == id } } }
            is NoteWrite.Conflict -> Outcome.Failed("The note changed on ${b.name} since it was read; refresh and try again").also { refresh() }
            is NoteWrite.Failed -> failed("${b.name}: ${w.error.message}")
        }
    }

    override suspend fun resolve(conflictId: String, choice: ConflictChoice): Outcome {
        val (mine, theirs) = stale.value[conflictId] ?: return unknown(conflictId)
        val b = open() ?: return failed(NOT_SET_UP)
        val write = when (choice) {
            ConflictChoice.KeepTheirs -> null
            ConflictChoice.KeepMine ->
                if (theirs == null) b.create(mine.title, mine.text, mine.pinned) else b.update(theirs, mine.title, mine.text, mine.pinned)
            ConflictChoice.KeepBoth -> b.create(mine.title, mine.text, mine.pinned)
        }
        if (write is NoteWrite.Failed) return failed("${b.name}: ${write.error.message}")
        if (write is NoteWrite.Conflict) return Outcome.Failed("The note changed again on ${b.name}; compare once more")
            .also { stale.update { it + (conflictId to (mine to write.current)) } }
        stale.update { it - conflictId }
        refresh()
        return Outcome.Ok()
    }

    override suspend fun pickFolder(): Loaded<FolderPick> = folderPicker()

    override suspend fun testAccount(account: CalDavAccount, password: String?): Outcome =
        Outcome.Unsupported("Save the account, then Refresh: the list shows whether the server answers")

    /** The back-end `[notes]` names now, null when none is set up or it cannot be opened. */
    private suspend fun open(): UserNotes? = backend()?.let(queue::observe)

    private suspend fun find(id: String): Note? = stored.value.firstOrNull { it.id == id }
        ?: run { refresh(); stored.value.firstOrNull { it.id == id } }

    private suspend fun written(w: NoteWrite, draft: NoteDraft): Outcome = when (w) {
        is NoteWrite.Saved -> Outcome.Ok().also { refresh() }
        is NoteWrite.Conflict -> Outcome.Failed("The note changed elsewhere; both copies are under Conflicts")
            .also { stale.update { it + ((draft.id ?: w.current?.id ?: draft.title) to (draft to w.current)) } }
        is NoteWrite.Failed -> failed(w.error.message)
    }

    private fun failed(why: String) = Outcome.Failed(why).also { lastProblem.value = why }

    private fun unknown(id: String) = Outcome.Failed("No note $id; refresh the list")

    private fun SendOutcome.toOutcome(): Outcome = when (this) {
        SendOutcome.Sent -> Outcome.Ok("Sent")
        SendOutcome.AlreadyThere -> Outcome.Ok("It was already there")
        SendOutcome.Conflict -> Outcome.Failed("The back-end has another note with this title; choose below")
        SendOutcome.OnThisDevice -> Outcome.Ok("Notes are kept on this device")
        is SendOutcome.Failed -> Outcome.Failed(reason)
    }

    private fun Note.summary() = NoteSummary(id, title, pinned, modified)

    private companion object {
        const val NOT_SET_UP = "No notes back-end is set up, or it cannot be opened; see the settings below"
        const val NO_PICKER = "No folder picker on this platform yet; set `[notes] folder` in config.toml"
    }
}
