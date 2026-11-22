package net.prototux.nothingeven.core.providers.notes

import net.prototux.nothingeven.core.data.notes.NoteRepository
import net.prototux.nothingeven.core.data.notes.RowWrite
import net.prototux.nothingeven.core.data.notes.StoredNote
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/** Notes in this app's database (D29 `local`); [Note.id] is the row id, [Note.version] its revision. */
class LocalNotes(private val repo: NoteRepository, private val clock: Clock = Clock.System) : NotesBackend {
    override val name: String = "this device"
    override val onThisDevice: Boolean get() = true

    override suspend fun list(): ProviderResult<List<Note>> = db { ProviderResult.Ok(repo.all().map(::note)) }

    override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite =
        write { NoteWrite.Saved(note(repo.add(title, body, pinned, clock.now()))) }

    override suspend fun update(base: Note, title: String, body: String, pinned: Boolean): NoteWrite = write {
        val (id, revision) = key(base) ?: return@write NoteWrite.Conflict(null)
        repo.update(id, revision, title, body, pinned, clock.now()).toWrite()
    }

    override suspend fun delete(base: Note): NoteWrite = write {
        val (id, revision) = key(base) ?: return@write NoteWrite.Conflict(null)
        repo.delete(id, revision).toWrite()
    }

    private fun key(n: Note): Pair<Long, Long>? {
        val id = n.id.toLongOrNull() ?: return null
        return id to (n.version?.toLongOrNull() ?: return null)
    }

    private fun RowWrite<StoredNote>.toWrite(): NoteWrite = when (this) {
        is RowWrite.Done -> NoteWrite.Saved(note(row))
        is RowWrite.Stale -> NoteWrite.Conflict(current?.let(::note))
    }

    private fun note(s: StoredNote) = Note(s.id.toString(), s.title, s.body, s.pinned, s.modified, s.revision.toString())

    private suspend fun <T> db(block: suspend () -> ProviderResult<T>): ProviderResult<T> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ProviderResult.Failed(ProviderError.Source("database: ${e::class.simpleName}"))
    }

    private suspend fun write(block: suspend () -> NoteWrite): NoteWrite = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        NoteWrite.Failed(ProviderError.Source("database: ${e::class.simpleName}"))
    }
}
