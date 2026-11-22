package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.ui.model.AssistantBackendId
import kotlin.time.Instant

/** Even AI as the screens see it: the backend that answers, its history, and a typed test question. */
interface Assistant {
    /** Backends this build can run; the screen offers the others as unavailable. */
    val backends: Set<AssistantBackendId>

    /** Whether each backend has what it needs (providers configured, lapin reachable), for the current settings. */
    val readiness: StateFlow<Map<AssistantBackendId, Readiness>>

    val history: AiHistory

    /**
     * Cold: runs [question] through the configured backend exactly like a spoken one (same pipeline, same
     * history), shown on the glasses when they are connected. Ends with one [AskEvent.Done]; cancelling the
     * collection ends the turn.
     */
    fun ask(question: String): Flow<AskEvent>
}

/** [detail] says what is missing, or which providers answer when [ready]. */
data class Readiness(val ready: Boolean, val detail: String)

sealed interface AskEvent {
    /** The next piece of the reply, in order. */
    data class Reply(val chunk: String) : AskEvent

    /** Something the backend did on the way (a web search, a device tool, a skill card), as one line. */
    data class Step(val text: String) : AskEvent

    /** Last event. [Outcome.Ok.detail] says where it was shown ("on the glasses", "here only: glasses off"). */
    data class Done(val outcome: Outcome) : AskEvent
}

data class AiSessionSummary(
    val id: Long,
    val startedAt: Instant,
    /** The first question, or the topic the backend named. */
    val title: String,
    val turns: Int,
    val backend: AssistantBackendId? = null,
)

data class AiTurnEntry(val at: Instant, val question: String, val answer: String)

/** The D7 `ai_session` / `ai_turn` tables. */
interface AiHistory {
    /**
     * Newest first, at most [limit]. A blank [query] lists everything; otherwise sessions whose questions or
     * answers contain it. Emits again whenever a matching session is saved or deleted.
     */
    fun sessions(query: String, limit: Int): Flow<List<AiSessionSummary>>

    /** Oldest first; empty when the session is gone. */
    suspend fun turns(session: Long): List<AiTurnEntry>

    suspend fun delete(session: Long): Outcome
}
