package net.prototux.nothingeven.core.features.notes

import kotlinx.coroutines.flow.MutableSharedFlow
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.notes.NoteDetail
import net.prototux.nothingeven.core.device.notes.NoteListDirection
import net.prototux.nothingeven.core.device.notes.NotePageText
import net.prototux.nothingeven.core.device.notes.NotePort
import net.prototux.nothingeven.core.device.notes.NoteRequest
import net.prototux.nothingeven.core.device.notes.NoteSummary
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.notes.Note
import net.prototux.nothingeven.core.providers.notes.NoteWrite
import net.prototux.nothingeven.core.providers.notes.NotesBackend
import kotlin.time.Instant

class FakeNotePort : NotePort {
    data class Listed(val requestId: Int, val notes: List<NoteSummary>, val more: Boolean)
    data class Drafted(val replaceFrom: Int, val text: String, val final: Boolean)

    override val requests = MutableSharedFlow<NoteRequest>(extraBufferCapacity = 16)
    val lists = mutableListOf<Listed>()
    val details = mutableListOf<NoteDetail?>()
    val pages = mutableListOf<NotePageText>()
    val drafts = mutableListOf<Drafted>()
    var refreshes = 0
    val offline = mutableListOf<Boolean>()
    val invalidated = mutableListOf<String>()

    override suspend fun list(requestId: Int, direction: NoteListDirection, from: String?, notes: List<NoteSummary>, more: Boolean) =
        PortResult.Ok.also { lists += Listed(requestId, notes, more) }

    override suspend fun detail(requestId: Int, noteId: String, detail: NoteDetail?) = PortResult.Ok.also { details += detail }
    override suspend fun page(requestId: Int, page: NotePageText) = PortResult.Ok.also { pages += page }

    override suspend fun draft(replaceFrom: Int, text: String, lines: Int, final: Boolean) =
        PortResult.Ok.also { drafts += Drafted(replaceFrom, text, final) }

    override suspend fun refresh() = PortResult.Ok.also { refreshes++ }
    override suspend fun invalidate(noteId: String) = PortResult.Ok.also { invalidated += noteId }
    override suspend fun offline(disconnected: Boolean) = PortResult.Ok.also { offline += disconnected }
}

/** Notes in memory; versions count writes, like the local database's revisions. */
class MemoryNotes(vararg initial: Note) : NotesBackend {
    override val name = "memory"
    val notes = initial.toMutableList()

    override suspend fun list(): ProviderResult<List<Note>> = ProviderResult.Ok(notes.toList())

    override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite =
        Note("n${notes.size}", title, body, pinned, Instant.fromEpochSeconds(2_000_000_000), "1").also { notes += it }.let { NoteWrite.Saved(it) }

    override suspend fun update(base: Note, title: String, body: String, pinned: Boolean): NoteWrite {
        val i = notes.indexOfFirst { it.id == base.id }
        if (i < 0) return NoteWrite.Conflict(null)
        if (notes[i].version != base.version) return NoteWrite.Conflict(notes[i])
        notes[i] = base.copy(title = title, body = body, pinned = pinned, version = ((base.version?.toInt() ?: 0) + 1).toString())
        return NoteWrite.Saved(notes[i])
    }

    override suspend fun delete(base: Note): NoteWrite = NoteWrite.Saved(base).also { notes.removeAll { it.id == base.id } }
}

/** [store] whose creates fail while [down] is set (CalDAV offline), or throw when [throws] (a revoked folder grant). */
class FlakyNotes(var down: Boolean = true, private val throws: Boolean = false, val store: MemoryNotes = MemoryNotes()) : NotesBackend by store {
    override val name = "flaky"

    override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite = when {
        !down -> store.create(title, body, pinned)
        throws -> throw IllegalStateException("folder grant revoked")
        else -> NoteWrite.Failed(ProviderError.Source("server unreachable"))
    }
}

fun note(i: Int, pinned: Boolean = false, body: String = "body $i") =
    Note("file$i.md", "Note $i", body, pinned, Instant.fromEpochSeconds(1_800_000_000L + i * 60), "1")
