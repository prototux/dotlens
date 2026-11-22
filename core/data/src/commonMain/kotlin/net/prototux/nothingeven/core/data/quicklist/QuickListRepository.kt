package net.prototux.nothingeven.core.data.quicklist

import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.db.NeDatabase
import net.prototux.nothingeven.core.data.notes.RowWrite
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

data class StoredTask(val id: Long, val title: String, val done: Boolean, val modified: Instant, val revision: Long)

/** D7 `quicklist`, in the order the tasks were added. Updates and deletes name the revision they read. */
class QuickListRepository internal constructor(private val db: NeDatabase, private val io: CoroutineContext) {
    private val q get() = db.quickListQueries

    suspend fun all(): List<StoredTask> = withContext(io) { q.all(::row).executeAsList() }

    suspend fun add(title: String, at: Instant): StoredTask = withContext(io) {
        q.transactionWithResult {
            q.insert(title, at.toEpochMilliseconds(), at.toEpochMilliseconds())
            q.byId(q.lastInsertedId().executeAsOne(), ::row).executeAsOne()
        }
    }

    suspend fun update(id: Long, revision: Long, title: String, done: Boolean, at: Instant): RowWrite<StoredTask> = withContext(io) {
        q.transactionWithResult {
            q.updateIfRevision(title, if (done) 1L else 0L, at.toEpochMilliseconds(), id, revision)
            val current = q.byId(id, ::row).executeAsOneOrNull()
            if (q.changes().executeAsOne() > 0L && current != null) RowWrite.Done(current) else RowWrite.Stale(current)
        }
    }

    suspend fun delete(id: Long, revision: Long): RowWrite<StoredTask> = withContext(io) {
        q.transactionWithResult {
            val before = q.byId(id, ::row).executeAsOneOrNull()
            q.deleteIfRevision(id, revision)
            if (q.changes().executeAsOne() > 0L && before != null) RowWrite.Done(before) else RowWrite.Stale(q.byId(id, ::row).executeAsOneOrNull())
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun row(id: Long, title: String, done: Long, created: Long, modified: Long, revision: Long) =
        StoredTask(id, title, done != 0L, Instant.fromEpochMilliseconds(modified), revision)
}
