package net.prototux.nothingeven.core.providers.assistant

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.device.audio.PcmChunk
import net.prototux.nothingeven.core.providers.llm.ToolSpec

/** [confirm]: the backend asks the wearer first; [silent]: the effect shows on the glasses, no spoken answer needed. */
data class DeviceTool(val spec: ToolSpec, val confirm: Boolean = false, val silent: Boolean = false)

/**
 * The glasses' actions offered to an assistant (lapin's 21 `g2_*` tools, docs/LAPIN.md §2); implemented by the
 * Even AI feature. [call] answers what the model reads, `{"ok": true, ...}` or `{"error": "why"}`; it may throw,
 * the backend turns that into an error result.
 */
interface DeviceTools {
    val tools: List<DeviceTool>

    suspend fun call(name: String, args: JsonObject): JsonObject

    companion object {
        val None: DeviceTools = object : DeviceTools {
            override val tools: List<DeviceTool> = emptyList()
            override suspend fun call(name: String, args: JsonObject): JsonObject = error("no device tools")
        }
    }
}

/** The backend's link; lapin's states (docs/LAPIN.md §3), always [Online] for a backend without one. */
sealed interface AssistantStatus {
    /** Not linked; [reason] says why when a link attempt failed. */
    data class Offline(val reason: String? = null) : AssistantStatus

    data object Connecting : AssistantStatus

    /** Connected but not approved yet: the user approves [deviceId] on the assistant's web UI. */
    data class Pending(val deviceId: String, val message: String) : AssistantStatus

    data class Online(val server: String) : AssistantStatus

    /** The server refused us (bad token, blocked device); retried slowly. */
    data class Refused(val message: String) : AssistantStatus
}

sealed interface AssistantEvent {
    /** The backend hears the microphone. */
    data object Listening : AssistantEvent

    /** The question so far; [final] once the backend stopped transcribing. */
    data class Question(val text: String, val final: Boolean) : AssistantEvent

    /** End of speech: the answer is on its way. */
    data object Thinking : AssistantEvent

    /** The next piece of the answer text. */
    data class Reply(val text: String) : AssistantEvent

    /** An answer without words (lapin `ack`: an earcon after a silent tool). */
    data class Ack(val name: String) : AssistantEvent

    /** The backend's own voice; play it through `AudioOut` when the user wants replies spoken. */
    data class Voice(val pcm: PcmChunk) : AssistantEvent

    /** The voice stream ended ([interrupted] = drop what is still queued). */
    data class VoiceEnd(val interrupted: Boolean) : AssistantEvent

    data class ToolRan(val name: String, val args: JsonObject, val result: JsonObject) : AssistantEvent

    /** A yes/no question before an action; answer with [AssistantBackend.confirm]. */
    data class Confirm(val summary: String, val tool: String) : AssistantEvent

    /** A line for the user ("I did not hear anything.", a server error). */
    data class Notice(val text: String) : AssistantEvent

    /**
     * The last event of a turn that ran. [followUp]: the answer was a question, so the caller opens the
     * microphone again with `session(..., followUp = true)`.
     */
    data class TurnEnd(val followUp: Boolean, val answered: Boolean) : AssistantEvent

    /** The last event of a turn that could not run or broke off (offline, link lost, no answer in time). */
    data class Failed(val error: ProviderError) : AssistantEvent

    /** Outside a turn: the server wants to hear the wearer (lapin `listen`). */
    data object ListenRequested : AssistantEvent

    /** Outside a turn: the server set our output volume, 0-100. */
    data class Volume(val percent: Int) : AssistantEvent
}

/**
 * An assistant that answers the Even AI screen (PLAN §2.1): Pipeline (our STT + LLM, in :core:features), Lapin.
 * Turns are cold flows: collecting one starts the turn, cancelling the collector cancels it on the backend.
 * One turn at a time; a new turn ends the previous one.
 */
interface AssistantBackend : Provider {
    val status: StateFlow<AssistantStatus>

    /** Events that arrive outside a turn ([AssistantEvent.ListenRequested], [AssistantEvent.Notice], ...). */
    val unsolicited: Flow<AssistantEvent>

    /**
     * Keeps the backend's link up, reconnecting, until cancelled. [tools] are offered for the whole link (lapin
     * declares them in its `hello`, so they cannot change per turn). Returns at once for a backend without a link.
     */
    suspend fun connect(tools: DeviceTools)

    /** A spoken turn: streams [mic] until the backend hears the end; [mic] ending first ends the speech by hand. */
    fun session(t: AiTrigger, mic: Flow<Pcm16k>, followUp: Boolean = false): Flow<AssistantEvent>

    /** A typed turn; [speak] asks for a spoken answer too. */
    fun ask(text: String, speak: Boolean = false): Flow<AssistantEvent>

    /** Answers the last [AssistantEvent.Confirm]; false when there is no link. */
    suspend fun confirm(yes: Boolean): Boolean

    companion object Kind : ProviderKind<AssistantBackend>("assistant")
}
