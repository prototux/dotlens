package net.prototux.nothingeven.core.providers.notes

import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import kotlin.time.Instant

/**
 * One note. [id] is the back-end's own key (file name, CalDAV href, database id); [version] what it compares
 * before a write (file mtime and size, ETag, revision).
 */
data class Note(
    val id: String,
    val title: String,
    val body: String,
    val pinned: Boolean,
    val modified: Instant,
    val version: String?,
)

/** The outcome of a write. On [Conflict] nothing was written; [current] is the stored copy (null: deleted). */
sealed interface NoteWrite {
    data class Saved(val note: Note) : NoteWrite
    data class Conflict(val current: Note?) : NoteWrite
    data class Failed(val error: ProviderError) : NoteWrite
}

/**
 * Where notes live (decision D29): a Markdown folder, CalDAV VJOURNAL (jtx Board compatible) or this app's
 * database. Writes name the copy they replace ([Note.version]); a back-end that finds another one returns
 * [NoteWrite.Conflict] and writes nothing: notes are never merged silently, the user decides.
 */
interface NotesBackend {
    /** For logs and the UI. */
    val name: String

    /** True for this app's own notes table ([LocalNotes]): nothing kept on this device needs sending there. */
    val onThisDevice: Boolean get() = false

    /** Every note, in no particular order. */
    suspend fun list(): ProviderResult<List<Note>>

    suspend fun create(title: String, body: String, pinned: Boolean = false): NoteWrite

    /** Replaces [base] (the copy the caller read) with the new content. */
    suspend fun update(base: Note, title: String, body: String, pinned: Boolean): NoteWrite

    suspend fun delete(base: Note): NoteWrite
}

