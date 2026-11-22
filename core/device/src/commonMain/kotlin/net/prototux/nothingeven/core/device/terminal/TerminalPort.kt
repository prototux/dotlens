package net.prototux.nothingeven.core.device.terminal

import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult

/**
 * The glasses' Terminal app (G2 SID 48, decision D34): a list of coding-agent sessions, the active session's
 * content and state, and query overlays the wearer answers. The phone draws nothing itself; it sends
 * [TerminalUpdate]s and gets [TerminalRequest]s. Session, content, query and agent ids are the glasses' 32-bit
 * ids; the feature maps the agent server's own ids onto them.
 *
 * The whole message flow is inferred from the 2.4.1 schema and `docs/specs/even-terminal-api.md` §6; nothing of it
 * is verified on hardware.
 */
interface TerminalPort : Port {
    /** What the wearer does in the Terminal app. Hot: requests while nobody collects are dropped. */
    val requests: Flow<TerminalRequest>

    suspend fun send(update: TerminalUpdate): PortResult

    companion object Key : PortKey<TerminalPort>("terminal")
}

data class TerminalAgent(val id: Int, val name: String)

data class TerminalSessionItem(val id: Int, val title: String, val agent: Int, val state: TerminalSessionState)

enum class TerminalSessionState { Idle, Thinking, Tool, Responding, AwaitUser }

enum class TerminalContentKind { UserInput, AgentResult, ToolActivity, Query, Answer }

enum class TerminalError { Fail, AsrFailed, NoHost, HostOffline }

enum class TerminalOverlay { None, InterruptConfirm, VoiceInput, Query }

enum class TerminalDisplay { None, Off, SessionList, SessionActive, NewSessionPending }

enum class TerminalVoice { Start, StopManual, StopTimeout, Confirm, Cancel }

/** Phone -> glasses. */
sealed interface TerminalUpdate {
    /** The app opens: the agents to pick from and the session list. [current] 0 = none. */
    data class Open(val agents: List<TerminalAgent>, val sessions: List<TerminalSessionItem>, val current: Int) : TerminalUpdate

    /** The phone ends the app; [error] null is a normal close. */
    data class Close(val error: TerminalError? = null) : TerminalUpdate

    data class Sessions(val sessions: List<TerminalSessionItem>, val current: Int) : TerminalUpdate

    data class State(val session: Int, val state: TerminalSessionState) : TerminalUpdate

    /** Creates or replaces content item [content] of [session]. */
    data class Upsert(val session: Int, val content: Int, val kind: TerminalContentKind, val text: String) : TerminalUpdate

    /** Brackets a run of upserts that belong together (one streamed answer). */
    data class Sync(val session: Int, val begin: Boolean) : TerminalUpdate

    data class Query(val session: Int, val query: Int, val question: String, val options: List<String>) : TerminalUpdate

    /** The word the glasses animate while the agent thinks. */
    data class ThinkingWord(val session: Int, val word: String) : TerminalUpdate

    /** The transcript of the wearer's voice input. */
    data class Asr(val text: String, val sentenceFinal: Boolean, val allFinal: Boolean) : TerminalUpdate

    data class Error(val error: TerminalError) : TerminalUpdate

    /** Answer to [TerminalRequest.SwitchSession]. */
    data class SwitchResult(val ok: Boolean) : TerminalUpdate

    /** The session the glasses now show. */
    data class SessionChanged(val session: Int) : TerminalUpdate

    /** A new session for [agent] waits for its first prompt. */
    data class NewSessionStart(val agent: Int) : TerminalUpdate

    data class NewSessionResult(val ok: Boolean) : TerminalUpdate
}

/** Glasses -> phone. */
sealed interface TerminalRequest {
    /** The wearer opened the Terminal app. */
    data object Start : TerminalRequest

    data object Exit : TerminalRequest

    data class Voice(val command: TerminalVoice) : TerminalRequest

    /** [option] is the index in [TerminalUpdate.Query.options], from 0. */
    data class QueryReply(val query: Int, val option: Int) : TerminalRequest

    data class Interrupt(val session: Int) : TerminalRequest

    data class SwitchSession(val session: Int, val fromNotification: Boolean) : TerminalRequest

    data class NewSession(val agent: Int) : TerminalRequest

    data object CancelNewSession : TerminalRequest

    data class Display(val display: TerminalDisplay, val session: Int, val overlay: TerminalOverlay) : TerminalRequest

    /** Focus, filter and dismiss reports the phone only logs. */
    data class Other(val what: String) : TerminalRequest
}
