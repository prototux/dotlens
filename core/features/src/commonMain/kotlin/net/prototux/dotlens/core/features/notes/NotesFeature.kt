package net.prototux.dotlens.core.features.notes

import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.audio.AudioIn
import net.prototux.dotlens.core.device.audio.FallbackAudioIn
import net.prototux.dotlens.core.device.audio.MicPort
import net.prototux.dotlens.core.device.notes.NotePort
import net.prototux.dotlens.core.features.Feature
import net.prototux.dotlens.core.features.FeatureContext
import net.prototux.dotlens.core.features.evenai.LocalTime
import net.prototux.dotlens.core.features.evenai.tools.NoteList
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.notes.Note
import net.prototux.dotlens.core.providers.notes.NoteWrite
import net.prototux.dotlens.core.providers.notes.NotesBackend
import net.prototux.dotlens.core.providers.settings.SettingsSchema
import net.prototux.dotlens.core.providers.stt.SttOptions
import net.prototux.dotlens.core.providers.stt.SttProvider

/**
 * [backend] is the back-end `[notes]` names right now (built by the app graph), null while it is not set up;
 * [audioIn] the phone or desktop microphone, used when the glasses' microphone is missing or silent.
 */
class NotesDeps(
    val backend: suspend () -> NotesBackend?,
    val audioIn: AudioIn? = null,
    val utcOffset: (Instant) -> Duration = { Duration.ZERO },
    /** This device's notes table: where a voice draft or a transcript goes when [backend] refuses it. */
    val local: NotesBackend? = null,
    /** For [NotesFeature.save], which also runs without glasses (no feature context). */
    val log: (String) -> Unit = {},
    /** The user's speech to text for voice drafts, read when the back-end is served; null: the context's. */
    val stt: suspend () -> SttProvider? = { null },
    /**
     * The "Not synced" list (D40, one per app): where a refused draft or transcript waits to be sent again; it
     * hears about every successful back-end call. Null: refused notes go to [local] only, nothing retries them.
     */
    val unsynced: UnsyncedNotes? = null,
)

/**
 * A write from the phone (pin, edit, delete, a conflict resolution) that met another copy: [mine] is what the
 * user wanted, [theirs] what is stored (null: the note was deleted). Shown to the user until [NotesFeature.resolve].
 */
data class NoteConflict(val mine: Note, val theirs: Note?)

/**
 * Notes and QuickNote (PLAN §4b, D29): the glasses' notes app served from the user's notes back-end (list,
 * detail pages, pins), voice drafts dictated through the user's STT and saved as notes, and the phone-side
 * edits of the UI. Notes are never merged: a write that meets a newer copy becomes a [NoteConflict] for the
 * user. [save] is the [NoteSink] of Transcribe and Conversate.
 */
class NotesFeature(private val deps: NotesDeps) : Feature, NoteSink {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(NotePort)
    override val settings: SettingsSchema = NotesSettings.schema

    private val notesState = MutableStateFlow<List<Note>>(emptyList())

    /** The notes as last read, in the glasses' order (pinned first, newest first). */
    val notes: StateFlow<List<Note>> = notesState.asStateFlow()

    private val conflictState = MutableStateFlow<List<NoteConflict>>(emptyList())
    val conflicts: StateFlow<List<NoteConflict>> = conflictState.asStateFlow()

    /** A phone-side change: the running session reloads and tells the glasses. */
    private val changed = Channel<Unit>(Channel.CONFLATED)
    private val editCount = MutableStateFlow(0)

    /** Counts the changes made on this phone, for [QuickNotesFeature]. */
    internal val edits: StateFlow<Int> = editCount.asStateFlow()

    /** Every note as the back-end has it now; null when it cannot be read. */
    internal suspend fun current(): List<Note>? = (backendOrNull()?.list() as? ProviderResult.Ok)?.value

    private fun edited() {
        changed.trySend(Unit)
        editCount.update { it + 1 }
    }

    override suspend fun run(ctx: FeatureContext) {
        val port = ctx.port(NotePort) ?: return
        ctx.settings.map { NotesSettings.from(it) }.distinctUntilChanged().collectLatest { s -> serve(ctx, port, s) }
    }

    private suspend fun serve(ctx: FeatureContext, port: NotePort, s: NotesSettings): Unit = coroutineScope {
        val backend = backendOrNull() ?: run {
            ctx.log("notes: no '${s.backend}' back-end set up; the glasses' notes app gets no answers")
            awaitCancellation()
        }
        val stt = deps.stt() ?: ctx.providers.first(SttProvider)
        val layout = NoteLayout(LocalTime(deps.utcOffset)) { ctx.clock.now() }
        val session = NotesSession(
            port, CurrentNotes(backend, ::backendOrNull), layout, stt?.let { Dictation(it, SttOptions(language = s.language)) }, microphone(ctx), this, ctx.log, deps.local,
            deps.unsynced,
        ) { notesState.value = it }
        changed.tryReceive()
        launch {
            while (true) {
                changed.receive()
                if (session.reload()) port.refresh().let { if (it != PortResult.Ok) ctx.log("notes: refresh $it") }
            }
        }
        try {
            port.requests.collect { session.handle(it) }
        } finally {
            withContext(NonCancellable) { session.rescue() }
        }
    }

    private fun microphone(ctx: FeatureContext): AudioIn? {
        val glasses = ctx.port(MicPort)?.native
        val phone = deps.audioIn
        if (glasses == null || phone == null) return glasses ?: phone
        return FallbackAudioIn(glasses, phone) { ctx.log("notes: $it; using the ${phone.name} microphone") }
    }

    /** On the user's back-end, else kept in this device's notes (logged as not synced); Failed only when neither took it. */
    override suspend fun save(title: String, body: String): NoteWrite = when (val f = fileNote(::backendOrNull, deps.local, title, body, deps.unsynced)) {
        is Filed.Synced -> NoteWrite.Saved(f.note).also { edited() }
        is Filed.KeptLocally -> NoteWrite.Saved(f.note).also {
            deps.log("notes: the notes back-end did not take a note (${f.reason}); kept in this device's notes, not synced")
        }
        is Filed.Lost -> NoteWrite.Failed(ProviderError.Source(f.reason))
    }

    suspend fun create(title: String, body: String, pinned: Boolean = false): NoteWrite = phoneWrite(null) { it.create(title, body, pinned) }

    suspend fun pin(note: Note, pinned: Boolean): NoteWrite =
        phoneWrite(note.copy(pinned = pinned)) { it.update(note, note.title, note.body, pinned) }

    suspend fun edit(note: Note, title: String, body: String): NoteWrite =
        phoneWrite(note.copy(title = title, body = body)) { it.update(note, title, body, note.pinned) }

    suspend fun delete(note: Note): NoteWrite = phoneWrite(note) { it.delete(note) }

    /** The user's choice for [c]: keep their version (written over the stored one, or re-created) or drop it. */
    suspend fun resolve(c: NoteConflict, keepMine: Boolean): NoteWrite? {
        conflictState.update { it - c }
        if (!keepMine) return null
        val theirs = c.theirs
        return if (theirs == null) {
            create(c.mine.title, c.mine.body, c.mine.pinned)
        } else {
            phoneWrite(c.mine) { it.update(theirs, c.mine.title, c.mine.body, c.mine.pinned) }
        }
    }

    /** Re-read the back-end now (the UI's refresh); ignored while the glasses are not connected. */
    fun refreshNow() {
        edited()
    }

    /** Even AI's notes source: the newest titles. */
    val noteList: NoteList = object : NoteList {
        override suspend fun recent(max: Int): List<String> {
            val all = (backendOrNull()?.list() as? ProviderResult.Ok)?.value ?: notesState.value
            return all.sortedByDescending { it.modified }.take(max).map { it.title }
        }
    }

    private suspend fun phoneWrite(mine: Note?, op: suspend (NotesBackend) -> NoteWrite): NoteWrite {
        val w = op(backend())
        when (w) {
            is NoteWrite.Saved -> edited()
            is NoteWrite.Conflict -> if (mine != null) conflictState.update { it + NoteConflict(mine, w.current) }
            is NoteWrite.Failed -> {}
        }
        return w
    }

    private suspend fun backend(): NotesBackend = backendOrNull() ?: NOT_SET_UP

    /** The user's back-end, its successful calls telling the unsynced list that it is back. */
    private suspend fun backendOrNull(): NotesBackend? = deps.backend()?.let { b -> deps.unsynced?.observe(b) ?: b }

    companion object {
        val ID = FeatureId("notes")

        private val NOT_SET_UP = object : NotesBackend {
            override val name = "none"
            private val failed = NoteWrite.Failed(ProviderError.Source("no notes back-end is set up"))
            override suspend fun list(): ProviderResult<List<Note>> = ProviderResult.Failed(failed.error)
            override suspend fun create(title: String, body: String, pinned: Boolean) = failed
            override suspend fun update(base: Note, title: String, body: String, pinned: Boolean) = failed
            override suspend fun delete(base: Note) = failed
        }
    }
}
