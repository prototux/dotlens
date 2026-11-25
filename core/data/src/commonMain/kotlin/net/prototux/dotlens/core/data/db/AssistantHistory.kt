package net.prototux.dotlens.core.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** What a history record holds (2.4.1 `EvenAIHistoryRecord` content). */
enum class TurnKind(val column: String) {
    Ask("ask"), Reply("reply"), Skill("skill"), Prompt("prompt");

    companion object {
        fun of(column: String): TurnKind = entries.firstOrNull { it.column == column }
            ?: error("ai_turn.kind '$column' is not one of ${entries.map { it.column }}")
    }
}

/** One record; [id] is the record id the glasses page and delete by. */
data class AiTurn(
    val id: Long,
    val sessionId: Long,
    val turnId: Long,
    val kind: TurnKind,
    val text: String,
    val skillJson: String?,
    val createdAt: Instant,
)

/** A session as the history list shows it. */
data class AiSessionSummary(
    val id: Long,
    val backend: String,
    val title: String,
    val startedAt: Instant,
    val endedAt: Instant?,
    val turns: Long,
    val lastAt: Instant,
)

enum class PageDirection { Older, Newer }

/**
 * Even AI sessions and their records (D7 `ai_session`, `ai_turn`), the local source of the glasses' history
 * pages (2.4.1 `EvenAIHistoryPageRequest`: anchor record, direction, at most n records). Nothing here
 * leaves the device.
 */
class AssistantHistory internal constructor(private val db: DotLensDatabase, private val io: CoroutineContext) {
    /** Returns the new session's id (the glasses' topicId). */
    suspend fun startSession(backend: String, at: Instant, title: String = ""): Long = withContext(io) {
        db.aiSessionQueries.transactionWithResult {
            db.aiSessionQueries.insert(backend, title, at.toEpochMilliseconds())
            db.aiSessionQueries.lastInsertedId().executeAsOne()
        }
    }

    /** Writes a session under an id reserved earlier (above [lastSessionId]). */
    suspend fun startSession(id: Long, backend: String, at: Instant, title: String = "") {
        withContext(io) { db.aiSessionQueries.insertWithId(id, backend, title, at.toEpochMilliseconds()) }
    }

    suspend fun lastSessionId(): Long = withContext(io) { db.aiSessionQueries.lastSessionId().executeAsOne() }

    suspend fun finishSession(id: Long, at: Instant) {
        withContext(io) { db.aiSessionQueries.finish(at.toEpochMilliseconds(), id) }
    }

    suspend fun setTitle(id: Long, title: String) {
        withContext(io) { db.aiSessionQueries.setTitle(title, id) }
    }

    /** Returns the new record's id. Fails with an SQL exception when [sessionId] does not exist. */
    suspend fun addTurn(
        sessionId: Long,
        turnId: Long,
        kind: TurnKind,
        text: String,
        at: Instant,
        skillJson: String? = null,
    ): Long = withContext(io) {
        db.aiTurnQueries.transactionWithResult {
            db.aiTurnQueries.insert(sessionId, turnId, kind.column, text, skillJson, at.toEpochMilliseconds())
            db.aiTurnQueries.lastInsertedId().executeAsOne()
        }
    }

    /** Rewrites a record's text, for a reply that was streamed in parts. */
    suspend fun setText(turn: Long, text: String) {
        withContext(io) { db.aiTurnQueries.setText(text, turn) }
    }

    /** Newest first. */
    fun sessions(limit: Long, beforeId: Long = Long.MAX_VALUE): Flow<List<AiSessionSummary>> =
        db.aiSessionQueries.summariesBefore(beforeId, limit, ::summary).asFlow().mapToList(io)

    /** Up to [limit] sessions after [afterId] (exclusive), newest first. */
    suspend fun sessionsAfter(afterId: Long, limit: Long): List<AiSessionSummary> = withContext(io) {
        db.aiSessionQueries.summariesAfter(afterId, limit, ::summary).executeAsList().reversed()
    }

    suspend fun session(id: Long): AiSessionSummary? = withContext(io) { db.aiSessionQueries.summaryById(id, ::summary).executeAsOneOrNull() }

    /** Newest first: sessions whose title or any record contains [text] (case-insensitive for ASCII, SQLite LIKE). */
    fun search(text: String, limit: Long): Flow<List<AiSessionSummary>> {
        val needle = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return db.aiSessionQueries.summariesMatching(needle, limit, ::summary).asFlow().mapToList(io)
    }

    /** The highest turn id stored, 0 when there is none. */
    suspend fun lastTurnId(): Long = withContext(io) { db.aiTurnQueries.lastTurnId().executeAsOne() }

    /** The records of turn [turnId], in order. */
    suspend fun turnRecords(turnId: Long): List<AiTurn> = withContext(io) { db.aiTurnQueries.byTurn(turnId, ::turn).executeAsList() }

    /** Replaces every record of turn [turnId] with [records], in one transaction. */
    suspend fun replaceTurn(sessionId: Long, turnId: Long, at: Instant, records: List<Pair<TurnKind, String>>) = withContext(io) {
        db.aiTurnQueries.transaction {
            db.aiTurnQueries.deleteByTurn(turnId)
            for ((kind, text) in records) db.aiTurnQueries.insert(sessionId, turnId, kind.column, text, null, at.toEpochMilliseconds())
        }
    }

    suspend fun deleteTurnRecords(turnId: Long) {
        withContext(io) { db.aiTurnQueries.deleteByTurn(turnId) }
    }

    fun turns(sessionId: Long): Flow<List<AiTurn>> = db.aiTurnQueries.bySession(sessionId, ::turn).asFlow().mapToList(io)

    /**
     * Up to [max] records next to [anchor] (exclusive), across sessions, ordered away from it: newest first when
     * going [PageDirection.Older]. A null anchor starts at the newest record (older) or the oldest (newer).
     */
    suspend fun page(anchor: Long?, direction: PageDirection, max: Long): List<AiTurn> = withContext(io) {
        when (direction) {
            PageDirection.Older -> db.aiTurnQueries.olderThan(anchor ?: Long.MAX_VALUE, max, ::turn)
            PageDirection.Newer -> db.aiTurnQueries.newerThan(anchor ?: Long.MIN_VALUE, max, ::turn)
        }.executeAsList()
    }

    suspend fun deleteTurn(id: Long) {
        withContext(io) { db.aiTurnQueries.delete(id) }
    }

    /** Deletes the session and its records. */
    suspend fun deleteSession(id: Long) {
        withContext(io) { db.aiSessionQueries.delete(id) }
    }

    private fun summary(id: Long, backend: String, title: String, started: Long, ended: Long?, turns: Long, last: Long) =
        AiSessionSummary(id, backend, title, instant(started), ended?.let(::instant), turns, instant(last))

    private fun turn(id: Long, session: Long, turnId: Long, kind: String, text: String, skill: String?, at: Long) =
        AiTurn(id, session, turnId, TurnKind.of(kind), text, skill, instant(at))
}

internal fun instant(ms: Long): Instant = Instant.fromEpochMilliseconds(ms)
