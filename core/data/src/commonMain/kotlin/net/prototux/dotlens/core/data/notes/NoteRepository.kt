package net.prototux.dotlens.core.data.notes

import kotlinx.coroutines.withContext
import net.prototux.dotlens.core.data.db.DotLensDatabase
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

data class StoredNote(
    val id: Long,
    val title: String,
    val body: String,
    val pinned: Boolean,
    val created: Instant,
    val modified: Instant,
    val revision: Long,
)

/** What a conditional write did: [Done] with the row as stored, or [Stale] with the row as it is now (null: gone). */
sealed interface RowWrite<out T> {
    data class Done<T>(val row: T) : RowWrite<T>
    data class Stale<T>(val current: T?) : RowWrite<T>
}

/** D7 `note`: pinned first, newest first. Updates and deletes name the revision they read. */
class NoteRepository internal constructor(private val db: DotLensDatabase, private val io: CoroutineContext) {
    private val q get() = db.noteQueries

    suspend fun all(): List<StoredNote> = withContext(io) { q.all(::row).executeAsList() }

    suspend fun byId(id: Long): StoredNote? = withContext(io) { q.byId(id, ::row).executeAsOneOrNull() }

    suspend fun add(title: String, body: String, pinned: Boolean, at: Instant): StoredNote = withContext(io) {
        q.transactionWithResult {
            q.insert(title, body, if (pinned) 1L else 0L, at.toEpochMilliseconds(), at.toEpochMilliseconds())
            q.byId(q.lastInsertedId().executeAsOne(), ::row).executeAsOne()
        }
    }

    suspend fun update(id: Long, revision: Long, title: String, body: String, pinned: Boolean, at: Instant): RowWrite<StoredNote> =
        withContext(io) {
            q.transactionWithResult {
                q.updateIfRevision(title, body, if (pinned) 1L else 0L, at.toEpochMilliseconds(), id, revision)
                val current = q.byId(id, ::row).executeAsOneOrNull()
                if (q.changes().executeAsOne() > 0L && current != null) RowWrite.Done(current) else RowWrite.Stale(current)
            }
        }

    /** [RowWrite.Done] carries the row as it was before the delete. */
    suspend fun delete(id: Long, revision: Long): RowWrite<StoredNote> = withContext(io) {
        q.transactionWithResult {
            val before = q.byId(id, ::row).executeAsOneOrNull()
            q.deleteIfRevision(id, revision)
            if (q.changes().executeAsOne() > 0L && before != null) RowWrite.Done(before) else RowWrite.Stale(q.byId(id, ::row).executeAsOneOrNull())
        }
    }

    private fun row(id: Long, title: String, body: String, pinned: Long, created: Long, modified: Long, revision: Long) =
        StoredNote(id, title, body, pinned != 0L, Instant.fromEpochMilliseconds(created), Instant.fromEpochMilliseconds(modified), revision)
}
