package net.prototux.nothingeven.core.features.evenai.history

import kotlin.time.Instant

/**
 * `[even_ai] save_history`: a session started while [keep] is false lives only in memory for this run (the
 * model still gets its earlier turns as context, the glasses can still page it); one started while it is true
 * goes to [saved]. Each session stays where it started, so turning the option over mid-session never splits
 * one. Ported from evenapp v1 `native/even_ai.py`, which skipped `append_history` when the option was off.
 *
 * Memory ids start at [MEMORY_IDS], far above any database id, so an id alone says which store owns it.
 */
class OptionalHistoryStore(private val saved: HistoryStore, private val keep: () -> Boolean) : HistoryStore {
    private val memory = MemoryHistoryStore(firstId = MEMORY_IDS)

    private fun owner(id: Long): HistoryStore = if (id >= MEMORY_IDS) memory else saved

    override suspend fun newSession(at: Instant): Long = (if (keep()) saved else memory).newSession(at)

    override suspend fun newTurn(session: Long, at: Instant): Long = owner(session).newTurn(session, at)

    override suspend fun saveTurn(turn: AiTurnRecord) = owner(turn.session).saveTurn(turn)

    override suspend fun session(id: Long): AiSessionRecord? = owner(id).session(id)

    override suspend fun sessions(before: Long?, after: Long?, limit: Int): List<AiSessionRecord> {
        val both = (memory.sessions(before, after, limit) + saved.sessions(before, after, limit)).sortedByDescending { it.id }
        return if (after != null) both.takeLast(limit) else both.take(limit)
    }

    override suspend fun turns(session: Long): List<AiTurnRecord> = owner(session).turns(session)

    override suspend fun turn(id: Long): AiTurnRecord? = owner(id).turn(id)

    override suspend fun deleteTurn(id: Long) = owner(id).deleteTurn(id)

    override suspend fun deleteSession(id: Long) = owner(id).deleteSession(id)

    companion object {
        /**
         * 2^38: unreachable by the database's growing ids, and low enough that [HistoryPager]'s record ids (twice
         * a turn id) stay below its topic anchors (2^40).
         */
        const val MEMORY_IDS = 274_877_906_944L
    }
}
