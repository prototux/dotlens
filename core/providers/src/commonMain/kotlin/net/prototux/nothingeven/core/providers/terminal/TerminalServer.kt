package net.prototux.nothingeven.core.providers.terminal

import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult

/** What a session is doing, as even-terminal reports it (`/sessions` `status`, `/status` `state`). */
enum class AgentState { Idle, Busy, Awaiting, Unknown }

/** One agent session on the server; [id] is the server's (a UUID), [provider] `claude`, `claude-sync` or `codex`. */
data class AgentSession(val id: String, val title: String, val provider: String, val state: AgentState)

data class ServerInfo(val provider: String, val version: String, val model: String)

data class PromptAccepted(val sessionId: String, val provider: String)

/** One item of [TerminalServer.events]. */
sealed interface StreamItem {
    /** The stream (re)connected; what follows may start with the replayed backlog (already de-duplicated). */
    data object Connected : StreamItem

    /** The stream dropped or went silent; it reconnects by itself after a back-off. */
    data class Down(val why: String) : StreamItem

    /** [id] is the server's monotonic message id, null when the server sent none. */
    data class Event(val id: Long?, val event: TerminalEvent) : StreamItem
}

/**
 * A coding-agent server the glasses' Terminal app talks to (decision D34): Even's even-terminal over HTTP + SSE
 * (`docs/specs/even-terminal-api.md`). Calls return failures, never throw. A null `provider` lets the server
 * use its default.
 */
interface TerminalServer : Provider {
    /** The agents to offer, the server's default first (`claude`, `codex`). */
    val agents: List<String>

    suspend fun info(provider: String? = null): ProviderResult<ServerInfo>

    /** The most recent sessions first, at most [limit] (the server's own default is 10). */
    suspend fun sessions(limit: Int = DEFAULT_SESSIONS): ProviderResult<List<AgentSession>>

    suspend fun status(sessionId: String, provider: String?): ProviderResult<AgentState>

    /** Starts a session when [sessionId] is null; the answer streams over [events]. */
    suspend fun prompt(text: String, sessionId: String?, provider: String?): ProviderResult<PromptAccepted>

    /** [decision] is one of the `key`s the permission request offered. */
    suspend fun permission(sessionId: String, decision: String, provider: String?): ProviderResult<Unit>

    /** [answers]: question key -> chosen answer. */
    suspend fun answer(sessionId: String, answers: Map<String, String>, provider: String?): ProviderResult<Unit>

    suspend fun interrupt(sessionId: String, provider: String?): ProviderResult<Unit>

    /**
     * The session's event stream, with the backlog replayed on every (re)connect and de-duplicated by id. Runs
     * until cancelled; a dead stream is reported as [StreamItem.Down] and retried.
     */
    fun events(sessionId: String, provider: String?): Flow<StreamItem>

    companion object Kind : ProviderKind<TerminalServer>("terminal") {
        const val DEFAULT_SESSIONS = 10
    }
}
