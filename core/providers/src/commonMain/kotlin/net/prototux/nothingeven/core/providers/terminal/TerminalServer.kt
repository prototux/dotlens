package net.prototux.nothingeven.core.providers.terminal

import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult

/** What a session is doing, as even-terminal reports it (`/sessions` `status`, `/status` `state`). */
enum class AgentState { Idle, Busy, Awaiting, Unknown }

/**
 * One agent session on the server; [id] is the server's (a UUID), [provider] `claude`, `claude-sync` or `codex`.
 * [readOnly]: the server lists it (idle) but did not start it in this run: its `/status` answers "Session not
 * found". It can be read, never prompted: a `/prompt` with its id spawns a costly resumed copy.
 */
data class AgentSession(
    val id: String,
    val title: String,
    val provider: String,
    val state: AgentState,
    val readOnly: Boolean = false,
)

data class ServerInfo(val provider: String, val version: String, val model: String)

data class PromptAccepted(val sessionId: String, val provider: String)

/**
 * `GET /api/update-check`: whether an even-terminal release is newer than the server's. The null fields are what
 * the server leaves null when its npm registry check fails ([error] then says why). [checkedAt] is passed on as the
 * server wrote it.
 */
data class UpdateCheck(
    val packageName: String?,
    val currentVersion: String?,
    val newestVersion: String?,
    val updateAvailable: Boolean?,
    val checkedAt: String?,
    val error: String? = null,
)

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

    /**
     * Starts a session when [sessionId] is null; the answer streams over [events]. A [sessionId] the server did not
     * start is refused before anything is posted ([isReadOnly] on the error): posting would resume a copy of it.
     */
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

    /** Whether the server has a newer release; servers without the route fail. */
    suspend fun updateCheck(): ProviderResult<UpdateCheck> =
        ProviderResult.Failed(ProviderError.BadResponse("this server has no update check"))

    companion object Kind : ProviderKind<TerminalServer>("terminal") {
        const val DEFAULT_SESSIONS = 10

        /** The refusal of [prompt] for a session the server did not start (its `/status` is a 404). */
        fun isReadOnly(e: ProviderError): Boolean = e is ProviderError.Http && e.status == NOT_FOUND

        internal const val NOT_FOUND = 404
    }
}
