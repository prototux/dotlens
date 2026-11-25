package net.prototux.nothingeven.core.data.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.db.conversate.ConversateRepository
import net.prototux.nothingeven.core.data.db.conversate.KnowledgeBase
import net.prototux.nothingeven.core.data.db.teleprompt.ScriptRepository
import net.prototux.nothingeven.core.data.notes.NoteOutbox
import net.prototux.nothingeven.core.data.notes.NotePinRepository
import net.prototux.nothingeven.core.data.notes.NoteRepository
import net.prototux.nothingeven.core.data.quicklist.QuickListRepository

/**
 * The app's SQLite database (decision D7) and its repositories. Opened by the platform
 * (`JvmDatabase.open`, `AndroidDatabase.open`), which creates the schema or migrates it (`<n>.sqm` files,
 * versioned from 1). Every repository call runs on [io].
 */
class AppDatabase(internal val driver: SqlDriver, private val io: CoroutineContext) : AutoCloseable {
    init {
        val found = userVersion(driver)
        if (found > SCHEMA_VERSION) {
            driver.close()
            throw DatabaseTooNewException(found)
        }
    }

    private val db = NeDatabase(driver)

    val history = AssistantHistory(db, io)
    val suggestions = SuggestionRepository(db, io)
    val health = HealthRepository(db, io)
    val unknownFrames = DbUnknownLog(db, io)
    val conversate = ConversateRepository(db, io)
    val knowledge = KnowledgeBase(db, driver, io)
    val notes = NoteRepository(db, io)
    val noteOutbox = NoteOutbox(db, io)
    val notePins = NotePinRepository(db, io)
    val quickList = QuickListRepository(db, io)
    val scripts = ScriptRepository(db, io)

    /** The tables a config export carries, as SQL ([DatabaseDump]). */
    suspend fun dump(out: Appendable) = withContext(io) { DatabaseDump.write(driver, out) }

    /** Replaces those tables with a dump made by [dump]; all or nothing. */
    suspend fun restore(dump: String) {
        withContext(io) { DatabaseDump.restore(driver, db, dump) }
        knowledge.reindex()
    }

    override fun close() = driver.close()

    companion object {
        val SCHEMA_VERSION: Long get() = NeDatabase.Schema.version

        internal fun userVersion(driver: SqlDriver): Long =
            driver.executeQuery(null, "PRAGMA user_version", { c -> QueryResult.Value(if (c.next().value) c.getLong(0) ?: 0L else 0L) }, 0).value
    }
}

/** The file was written by a newer app; it is left untouched. */
class DatabaseTooNewException(val version: Long) :
    IllegalStateException("database schema $version is newer than this app (${AppDatabase.SCHEMA_VERSION})")
