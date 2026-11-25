package net.prototux.nothingeven.core.features.evenai.history

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.AiPrompt
import kotlin.time.Instant

/** One Even AI session (D7 `ai_session`): the topic of the glasses' history list. */
data class AiSessionRecord(val id: Long, val startedAt: Instant, val endedAt: Instant, val title: String, val turns: Int)

/** One question and its answer (D7 `ai_turn`). [failed] is the error shown instead of an answer. */
data class AiTurnRecord(
    val id: Long,
    val session: Long,
    val at: Instant,
    val question: String,
    val answer: String = "",
    val failed: AiPrompt? = null,
)

/**
 * Even AI history, implemented by :core:data (D7 `ai_session`, `ai_turn`). Ids are positive and grow; a session's
 * title is its first question and its end the time of its last turn.
 */
interface HistoryStore {
    suspend fun newSession(at: Instant): Long

    suspend fun newTurn(session: Long, at: Instant): Long

    /** Replaces the turn's question, answer and failure. */
    suspend fun saveTurn(turn: AiTurnRecord)

    suspend fun session(id: Long): AiSessionRecord?

    /** Newest first; [before]/[after] are exclusive session ids. Sessions without a saved turn are left out. */
    suspend fun sessions(before: Long? = null, after: Long? = null, limit: Int): List<AiSessionRecord>

    /** Oldest first. */
    suspend fun turns(session: Long): List<AiTurnRecord>

    suspend fun turn(id: Long): AiTurnRecord?

    suspend fun deleteTurn(id: Long)

    suspend fun deleteSession(id: Long)
}

/**
 * A [HistoryStore] in memory: tests, and the sessions kept only for this run ([OptionalHistoryStore]). Session
 * and turn ids share one counter starting at [firstId].
 */
class MemoryHistoryStore(firstId: Long = 1) : HistoryStore {
    private val lock = Mutex()
    private val sessionStarts = mutableMapOf<Long, Instant>()
    private val turnList = mutableListOf<AiTurnRecord>()
    private var lastId = firstId - 1

    override suspend fun newSession(at: Instant): Long = lock.withLock { (++lastId).also { sessionStarts[it] = at } }

    override suspend fun newTurn(session: Long, at: Instant): Long = lock.withLock {
        (++lastId).also { turnList += AiTurnRecord(it, session, at, "") }
    }

    override suspend fun saveTurn(turn: AiTurnRecord) {
        lock.withLock {
            val i = turnList.indexOfFirst { it.id == turn.id }
            if (i >= 0) turnList[i] = turn else turnList += turn
        }
    }

    override suspend fun session(id: Long): AiSessionRecord? = lock.withLock { summary(id) }

    override suspend fun sessions(before: Long?, after: Long?, limit: Int): List<AiSessionRecord> = lock.withLock {
        sessionStarts.keys.asSequence()
            .filter { (before == null || it < before) && (after == null || it > after) }
            .sortedDescending()
            .mapNotNull { summary(it) }
            .let { all -> if (after != null) all.toList().takeLast(limit) else all.take(limit).toList() }
    }

    override suspend fun turns(session: Long): List<AiTurnRecord> = lock.withLock { saved(session) }

    override suspend fun turn(id: Long): AiTurnRecord? = lock.withLock { turnList.firstOrNull { it.id == id } }

    override suspend fun deleteTurn(id: Long) {
        lock.withLock { turnList.removeAll { it.id == id } }
    }

    override suspend fun deleteSession(id: Long) {
        lock.withLock {
            sessionStarts.remove(id)
            turnList.removeAll { it.session == id }
        }
    }

    private fun saved(session: Long) = turnList.filter { it.session == session && it.question.isNotEmpty() }.sortedBy { it.id }

    private fun summary(id: Long): AiSessionRecord? {
        val start = sessionStarts[id] ?: return null
        val turns = saved(id).ifEmpty { return null }
        return AiSessionRecord(id, start, turns.last().at, turns.first().question, turns.size)
    }
}
