package net.prototux.nothingeven.core.data.db.teleprompt

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.db.NeDatabase
import net.prototux.nothingeven.core.data.db.instant
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

/** A teleprompter script; [sourceName] is the file it was imported from. */
data class Script(
    val id: Long,
    val title: String,
    val body: String,
    val sourceName: String?,
    val created: Instant,
    val updated: Instant,
    val lastUsed: Instant?,
)

/** The teleprompter's scripts (table `script`), most recently used or edited first. */
class ScriptRepository internal constructor(private val db: NeDatabase, private val io: CoroutineContext) {
    fun recent(limit: Long): Flow<List<Script>> = db.scriptQueries.recent(limit, ::script).asFlow().mapToList(io)

    suspend fun recentOnce(limit: Long): List<Script> = withContext(io) { db.scriptQueries.recent(limit, ::script).executeAsList() }

    suspend fun byId(id: Long): Script? = withContext(io) { db.scriptQueries.byId(id, ::script).executeAsOneOrNull() }

    /** Adds a script; returns its id. A blank title becomes "Script". */
    suspend fun add(title: String, body: String, at: Instant, sourceName: String? = null): Long = withContext(io) {
        db.scriptQueries.transactionWithResult {
            val ms = at.toEpochMilliseconds()
            db.scriptQueries.insert(title.trim().ifEmpty { DEFAULT_TITLE }, body, sourceName, ms, ms)
            db.scriptQueries.lastInsertedId().executeAsOne()
        }
    }

    /** Imports a `.txt` or `.md` file ([ScriptImport]); the id of the new script, or why it was refused. */
    suspend fun import(fileName: String, content: ByteArray, at: Instant): Result<Long> =
        when (val r = ScriptImport.read(fileName, content)) {
            is ScriptImportResult.Refused -> Result.failure(IllegalArgumentException(r.why))
            is ScriptImportResult.Ok -> Result.success(add(r.title, r.body, at, sourceName = fileName.substringAfterLast('/')))
        }

    suspend fun update(id: Long, title: String, body: String, at: Instant) {
        withContext(io) { db.scriptQueries.update(title.trim().ifEmpty { DEFAULT_TITLE }, body, at.toEpochMilliseconds(), id) }
    }

    /** The script was started (from the phone or the glasses' list). */
    suspend fun used(id: Long, at: Instant) {
        withContext(io) { db.scriptQueries.markUsed(at.toEpochMilliseconds(), id) }
    }

    suspend fun delete(id: Long) {
        withContext(io) { db.scriptQueries.delete(id) }
    }

    private fun script(id: Long, title: String, body: String, source: String?, created: Long, updated: Long, used: Long?) =
        Script(id, title, body, source, instant(created), instant(updated), used?.let(::instant))

    private companion object {
        const val DEFAULT_TITLE = "Script"
    }
}
