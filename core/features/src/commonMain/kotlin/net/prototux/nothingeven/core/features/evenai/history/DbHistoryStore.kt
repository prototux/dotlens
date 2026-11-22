package net.prototux.nothingeven.core.features.evenai.history

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.data.db.AiTurn
import net.prototux.nothingeven.core.data.db.AssistantHistory
import net.prototux.nothingeven.core.data.db.TurnKind
import net.prototux.nothingeven.core.device.AiPrompt
import kotlin.time.Instant

/**
 * [HistoryStore] on the database (D7 `ai_session`, `ai_turn`). A turn is stored as its records: the question
 * (`ask`), the answer (`reply`) and the failure shown instead (`prompt`, the [AiPrompt] name), all with the
 * turn's id in `turn_id`. Saving a turn replaces its records.
 *
 * A new session only reserves its id: the row is written with its first saved turn, so a popup opened and
 * closed without a question leaves nothing behind (P4 review: every wake-up used to insert an empty session).
 */
class DbHistoryStore(private val db: AssistantHistory, private val backend: () -> String = { "pipeline" }) : HistoryStore {
    private val lock = Mutex()
    private var lastTurn = 0L
    private var lastSession = 0L
    private val pending = mutableMapOf<Long, Pending>()

    private class Pending(val backend: String, val at: Instant)

    override suspend fun newSession(at: Instant): Long = lock.withLock {
        (maxOf(lastSession, db.lastSessionId()) + 1).also {
            lastSession = it
            pending[it] = Pending(backend(), at)
        }
    }

    // Turn ids only reach the database when a turn is saved, so ids handed out but not saved yet are kept here.
    override suspend fun newTurn(session: Long, at: Instant): Long = lock.withLock {
        (maxOf(lastTurn, db.lastTurnId()) + 1).also { lastTurn = it }
    }

    override suspend fun saveTurn(turn: AiTurnRecord) {
        lock.withLock { pending.remove(turn.session) }?.let { db.startSession(turn.session, it.backend, it.at) }
        val records = buildList {
            add(TurnKind.Ask to turn.question)
            if (turn.answer.isNotEmpty()) add(TurnKind.Reply to turn.answer)
            turn.failed?.let { add(TurnKind.Prompt to it.name) }
        }
        db.replaceTurn(turn.session, turn.id, turn.at, records)
        val s = db.session(turn.session)
        if (s != null && s.title.isEmpty() && turn.question.isNotEmpty()) db.setTitle(turn.session, turn.question)
    }

    override suspend fun session(id: Long): AiSessionRecord? = record(id)

    override suspend fun sessions(before: Long?, after: Long?, limit: Int): List<AiSessionRecord> {
        // Sessions without a saved turn are skipped, so a page is read in batches until it is full.
        val out = mutableListOf<AiSessionRecord>()
        var cursor = if (after != null) after else before ?: Long.MAX_VALUE
        while (out.size < limit) {
            val batch = if (after != null) {
                db.sessionsAfter(cursor, limit.toLong()).reversed()
            } else {
                db.sessions(limit.toLong(), cursor).first()
            }
            if (batch.isEmpty()) break
            for (s in batch) if (out.size < limit && (before == null || s.id < before)) record(s.id)?.let(out::add)
            cursor = batch.last().id
        }
        return if (after != null) out.reversed() else out
    }

    override suspend fun turns(session: Long): List<AiTurnRecord> =
        db.turns(session).first().groupBy { it.turnId }.mapNotNull { (_, r) -> toTurn(r) }.sortedBy { it.id }

    override suspend fun turn(id: Long): AiTurnRecord? = toTurn(db.turnRecords(id))

    override suspend fun deleteTurn(id: Long) = db.deleteTurnRecords(id)

    override suspend fun deleteSession(id: Long) {
        lock.withLock { pending.remove(id) }
        db.deleteSession(id)
    }

    private suspend fun record(id: Long): AiSessionRecord? {
        val s = db.session(id) ?: return null
        val turns = turns(id).ifEmpty { return null }
        return AiSessionRecord(id, s.startedAt, turns.last().at, s.title.ifEmpty { turns.first().question }, turns.size)
    }

    private fun toTurn(records: List<AiTurn>): AiTurnRecord? {
        val ask = records.firstOrNull { it.kind == TurnKind.Ask } ?: return null
        if (ask.text.isEmpty()) return null
        return AiTurnRecord(
            id = ask.turnId,
            session = ask.sessionId,
            at = ask.createdAt,
            question = ask.text,
            answer = records.filter { it.kind == TurnKind.Reply }.joinToString("") { it.text },
            failed = records.firstOrNull { it.kind == TurnKind.Prompt }?.let { p -> AiPrompt.entries.firstOrNull { it.name == p.text } },
        )
    }
}
