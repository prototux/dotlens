package net.prototux.dotlens.core.features.notes

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.audio.AudioException
import net.prototux.dotlens.core.device.audio.AudioIn
import net.prototux.dotlens.core.device.notes.DraftAction
import net.prototux.dotlens.core.device.notes.NoteListDirection
import net.prototux.dotlens.core.device.notes.NotePort
import net.prototux.dotlens.core.device.notes.NoteRequest
import net.prototux.dotlens.core.device.notes.VoiceAction
import net.prototux.dotlens.core.features.evenai.until
import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.notes.Note
import net.prototux.dotlens.core.providers.notes.NotesBackend

/**
 * Answers the glasses' notes app from [backend] while one connection lasts: the list in batches (pinned first,
 * newest first), a note's detail and pages, and the voice draft (dictated through [dictation] from [mic],
 * saved as a new note). [scope] runs the dictation next to the request loop.
 */
internal class NotesSession(
    private val port: NotePort,
    private val backend: NotesBackend,
    private val layout: NoteLayout,
    private val dictation: Dictation?,
    private val mic: AudioIn?,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
    /** This device's notes table, where a draft [backend] refuses is kept (see [fileNote]). */
    private val local: NotesBackend? = null,
    /** Where a refused draft waits to be sent again (D40); null: [local] only. */
    private val unsynced: UnsyncedNotes? = null,
    /** A draft was saved, or the list was read: the feature's phone-side view follows. */
    private val listed: (List<Note>) -> Unit,
) {
    private var notes: List<Note> = emptyList()
    private var ids = NoteIds(emptyList())
    private var loaded = false

    /** Guards [draft] between the dictation and the requests. */
    private val draftLock = Mutex()
    private val draft = NoteDraft()
    private var stop: CompletableDeferred<Unit>? = null
    private var listening: Job? = null

    suspend fun handle(r: NoteRequest) {
        when (r) {
            is NoteRequest.Opened -> reload()
            NoteRequest.Closed -> discard()
            is NoteRequest.ListPage -> list(r)
            is NoteRequest.Detail -> {
                val n = note(r.noteId)
                report("detail", port.detail(r.requestId, r.noteId, n?.let { layout.detail(r.noteId, it) }))
            }
            is NoteRequest.Page -> {
                val page = note(r.noteId)?.let { layout.page(r.noteId, it, r.page) }
                if (page == null) report("page", port.invalidate(r.noteId)) else report("page", port.page(r.requestId, page))
            }
            is NoteRequest.Draft -> draftAction(r.action)
            is NoteRequest.Voice -> voice(r.action)
        }
    }

    /** Reads the back-end again; false (the old list kept) when it failed. */
    suspend fun reload(): Boolean = when (val r = backend.list()) {
        is ProviderResult.Failed -> false.also { log("notes: ${backend.name}: ${r.error.message}") }
        is ProviderResult.Ok -> true.also {
            notes = sorted(r.value)
            ids = NoteIds(notes)
            loaded = true
            listed(notes)
        }
    }

    private suspend fun list(r: NoteRequest.ListPage) {
        if (!loaded) reload()
        val at = r.from?.let { from -> notes.indexOfFirst { ids.wire(it) == from } }?.takeIf { it >= 0 }
        val (batch, more) = when {
            r.direction == NoteListDirection.Down && at != null -> notes.drop(at + 1).let { it.take(BATCH) to (it.size > BATCH) }
            r.direction == NoteListDirection.Up && at != null -> notes.take(at).let { it.takeLast(BATCH) to (it.size > BATCH) }
            // A first batch, or a pivot that is gone: start over from the top.
            else -> notes.take(BATCH) to (notes.size > BATCH)
        }
        val summaries = batch.map { layout.summary(ids.wire(it), it) }
        report("list", port.list(r.requestId, r.direction, r.from, summaries, more))
    }

    private suspend fun note(wireId: String): Note? {
        if (!loaded) reload()
        return ids.note(wireId)
    }

    private suspend fun draftAction(a: DraftAction) {
        when (a) {
            DraftAction.Create, DraftAction.Discard -> discard()
            DraftAction.Undo -> draftLock.withLock { if (draft.undo()) show(final = true) }
            DraftAction.Save -> save()
        }
    }

    private suspend fun voice(a: VoiceAction) {
        when (a) {
            VoiceAction.Start -> listen()
            VoiceAction.StopManual, VoiceAction.StopTimeout -> stop?.complete(Unit)
        }
    }

    private suspend fun listen() {
        val d = dictation
        val audio = mic
        if (d == null || audio == null) {
            log("notes: no ${if (d == null) "speech-to-text provider" else "microphone"} for the voice draft")
            report("offline", port.offline(true))
            return
        }
        listening?.let { stop?.complete(Unit); it.join() }
        val signal = CompletableDeferred<Unit>()
        stop = signal
        listening = scope.launch {
            val r = try {
                d.run(audio.capture().until(signal)) { partial ->
                    draftLock.withLock {
                        draft.live(partial)
                        show(final = false)
                    }
                }
            } catch (e: AudioException) {
                // Only this dictation: what was dictated before stays, and so does the Notes app.
                ProviderResult.Failed(ProviderError.Source("microphone failed: ${e.message}"))
            }
            draftLock.withLock {
                when (r) {
                    is ProviderResult.Ok -> draft.finish(r.value)
                    is ProviderResult.Failed -> {
                        log("notes: dictation failed: ${r.error.message}")
                        draft.finish("")
                        report("offline", port.offline(true))
                    }
                }
                show(final = true)
            }
        }
    }

    /** The draft is cleared only once it is stored somewhere; when nothing took it, it stays for another Save. */
    private suspend fun save() {
        stop?.complete(Unit)
        listening?.join()
        val text = draftLock.withLock { draft.text }
        if (text.isBlank()) return log("notes: empty draft, nothing saved")
        when (val f = fileNote({ backend }, local, NoteDraft.title(text), text, unsynced)) {
            is Filed.Synced -> {
                draftLock.withLock { draft.clear() }
                reload()
                report("refresh", port.refresh())
            }
            is Filed.KeptLocally -> {
                draftLock.withLock { draft.clear() }
                log("notes: ${backend.name} did not take the draft (${f.reason}); kept in this device's notes, not synced")
            }
            is Filed.Lost -> {
                log("notes: the draft was not saved (${f.reason}); it is kept, Save again to retry")
                report("offline", port.offline(true))
            }
        }
    }

    /**
     * The session ends with a draft nobody saved (the link dropped, a setting changed): filed as a note, since a long
     * dictation cannot be repeated.
     */
    suspend fun rescue() {
        listening?.cancelAndJoin()
        val text = draftLock.withLock { draft.text }
        if (text.isNotBlank()) {
            when (val f = fileNote({ backend }, local, NoteDraft.title(text), text, unsynced)) {
                is Filed.Synced -> log("notes: the session ended with an unsaved draft; saved as a note")
                is Filed.KeptLocally -> log("notes: the session ended with an unsaved draft; kept in this device's notes, not synced")
                is Filed.Lost -> log("notes: the session ended and its draft could not be saved (${f.reason})")
            }
        }
        discard()
    }

    suspend fun discard() {
        listening?.cancel()
        listening = null
        stop = null
        draftLock.withLock { draft.clear() }
    }

    /** Called with [draftLock] held. */
    private suspend fun show(final: Boolean) {
        val e = draft.edit()
        report("draft", port.draft(e.replaceFrom, e.tail, e.lines, final))
    }

    private fun report(what: String, r: PortResult) {
        if (r != PortResult.Ok) log("notes: $what: $r")
    }

    companion object {
        /** Notes per list answer. Ours; the firmware's batch size is unknown. */
        const val BATCH = 10

        fun sorted(notes: List<Note>): List<Note> = notes.sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.modified })
    }
}
