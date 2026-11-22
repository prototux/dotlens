package net.prototux.nothingeven.ui.apps.notes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.ui.apps.CalDavAccountEditor
import net.prototux.nothingeven.ui.apps.CalDavUi
import net.prototux.nothingeven.ui.apps.editApps
import net.prototux.nothingeven.ui.apps.refused
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.AppSecret
import net.prototux.nothingeven.ui.graph.ConflictChoice
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.NoteConflict
import net.prototux.nothingeven.ui.graph.NoteDraft
import net.prototux.nothingeven.ui.graph.NoteSummary
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.UnsyncedChoice
import net.prototux.nothingeven.ui.graph.UnsyncedNote
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.NotesBackendId
import net.prototux.nothingeven.ui.model.NotesSettings

data class NotesUi(
    val settings: NotesSettings = NotesSettings(),
    val enabled: Boolean = true,
    val available: Set<NotesBackendId> = setOf(NotesBackendId.Local),
    val notes: List<NoteSummary> = emptyList(),
    val conflicts: List<NoteConflict> = emptyList(),
    val problem: String? = null,
    /** Notes the back-end refused, kept here until they are sent again (D40). */
    val unsynced: List<UnsyncedNote> = emptyList(),
    /** The note being written or read; null shows the list. */
    val editor: NoteDraft? = null,
    /** The conflict shown in full, by id. */
    val openConflict: String? = null,
    val caldav: CalDavUi = CalDavUi(),
    val actions: ActionStatus = ActionStatus(),
)

/**
 * Notes: the back-end (D29) with its folder or account, the notes list and editor, the notes not synced yet (D40)
 * and the sync conflicts to settle (shown in full, never merged silently).
 */
class NotesModel(graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val backend = graph.apps.notes
    private val secrets = graph.apps.secrets

    val account = CalDavAccountEditor(
        actions, secrets, AppSecret.NotesPassword,
        current = { graph.settings.settings.value.apps.notes.account },
        save = { change -> edit(CalDavAccountEditor.SAVE) { it.copy(account = change(it.account)) } },
        test = backend::testAccount,
    )

    private val draft = MutableStateFlow<NoteDraft?>(null)
    private val openConflict = MutableStateFlow<String?>(null)

    private data class Data(
        val notes: List<NoteSummary>,
        val conflicts: List<NoteConflict>,
        val problem: String?,
        val stored: Set<AppSecret>,
        val test: Outcome?,
        val unsynced: List<UnsyncedNote> = emptyList(),
        val editor: NoteDraft? = null,
        val openConflict: String? = null,
    )

    private val data = combine(backend.notes, backend.conflicts, backend.problem, secrets.stored, account.testResult) { n, c, p, st, r ->
        Data(n, c, p, st, r)
    }.let { base ->
        combine(base, backend.unsynced, draft, openConflict) { d, u, e, o -> d.copy(unsynced = u, editor = e, openConflict = o) }
    }

    val state: StateFlow<NotesUi> = combine(graph.settings.settings, data, actions.status) { s, d, a ->
        val n = s.apps.notes
        NotesUi(
            settings = n,
            enabled = s.feature(Feature.Notes).enabled,
            available = backend.backends,
            notes = d.notes,
            conflicts = d.conflicts,
            problem = d.problem,
            unsynced = d.unsynced,
            editor = d.editor,
            openConflict = d.openConflict?.takeIf { id -> d.conflicts.any { it.id == id } },
            caldav = account.ui(n.account, d.stored, a.isRunning(CalDavAccountEditor.TEST), d.test),
            actions = a,
        )
    }.stateIn(scope, SharingStarted.Eagerly, NotesUi(graph.settings.settings.value.apps.notes, available = backend.backends))

    /** A Markdown folder back-end needs a folder: picking it without one opens the picker first. */
    fun setBackend(id: NotesBackendId) {
        if (actions.refused(SAVE, if (id !in backend.backends) "${id.label} is not available on this device" else null)) return
        edit(SAVE) { it.copy(backend = id) }
        if (id == NotesBackendId.MarkdownFolder && state.value.settings.folder.isEmpty()) pickFolder()
    }

    /** The platform's folder picker; the choice is saved, a cancelled pick changes nothing. */
    fun pickFolder() = actions.run(PICK) {
        when (val r = backend.pickFolder()) {
            is Loaded.Failed -> r.outcome
            is Loaded.Ok -> {
                edit(SAVE) { it.copy(folder = r.value.location) }
                Outcome.Ok(r.value.label)
            }
        }
    }

    fun resolve(conflictId: String, choice: ConflictChoice) = actions.run(RESOLVE) {
        backend.resolve(conflictId, choice).also { if (it is Outcome.Ok) openConflict.update { o -> o.takeUnless { o == conflictId } } }
    }

    /** Shows both copies in full; null closes. */
    fun showConflict(id: String?) {
        openConflict.value = id
    }

    /** One more try on the back-end for a note that stayed on this device. */
    fun sendAgain(id: String) = actions.run(SEND_AGAIN) { backend.sendAgain(id) }

    /** Settles an unsynced note the back-end has another copy of, or drops or keeps it here (never merged). */
    fun choose(id: String, choice: UnsyncedChoice) = actions.run(CHOOSE) { backend.choose(id, choice) }

    /**
     * Every note not synced and not in conflict, one after the other; stops at the first the back-end still
     * refuses. Conflicts wait for the user's choice.
     */
    fun sendAllAgain() = actions.run(SEND_AGAIN) {
        val waiting = state.value.unsynced.filter { it.theirs == null }
        for (n in waiting) {
            val r = backend.sendAgain(n.id)
            if (r !is Outcome.Ok) return@run r
        }
        Outcome.Ok(if (waiting.size == 1) "1 note sent" else "${waiting.size} notes sent")
    }

    fun newNote() {
        draft.value = NoteDraft(id = null, title = "", text = "")
    }

    fun openNote(id: String) = actions.run(OPEN) {
        when (val r = backend.note(id)) {
            is Loaded.Ok -> Outcome.Ok().also { draft.value = r.value }
            is Loaded.Failed -> r.outcome
        }
    }

    fun closeNote() {
        draft.value = null
    }

    /** A note needs a title or some text; the editor closes once the back-end has it. */
    fun saveNote(note: NoteDraft) {
        val problem = if (note.title.isBlank() && note.text.isBlank()) "Write something first" else null
        if (actions.refused(SAVE_NOTE, problem)) return
        actions.run(SAVE_NOTE) {
            backend.save(note.copy(title = note.title.trim())).also { if (it is Outcome.Ok) draft.value = null }
        }
    }

    fun deleteNote(id: String) = actions.run(DELETE_NOTE) {
        backend.delete(id).also { if (it is Outcome.Ok) draft.update { e -> e.takeUnless { e?.id == id } } }
    }

    fun refresh() = actions.run(REFRESH) { backend.refresh() }

    fun dismissNotice() = actions.dismiss()

    private fun edit(name: String, change: (NotesSettings) -> NotesSettings) = editor.editApps(name) { it.copy(notes = change(it.notes)) }

    companion object {
        const val SAVE = "Save Notes settings"
        const val PICK = "Pick the notes folder"
        const val RESOLVE = "Settle conflict"
        const val REFRESH = "Refresh notes"
        const val SEND_AGAIN = "Send again"
        const val CHOOSE = "Settle unsynced note"
        const val OPEN = "Open note"
        const val SAVE_NOTE = "Save note"
        const val DELETE_NOTE = "Delete note"
    }
}
