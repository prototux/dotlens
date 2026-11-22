package net.prototux.nothingeven.core.features.evenai.backend

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.device.audio.PcmChunk
import net.prototux.nothingeven.core.features.evenai.tools.DeviceTools
import net.prototux.nothingeven.core.features.evenai.tools.ToolArgs
import net.prototux.nothingeven.core.features.evenai.tools.ToolSpec
import net.prototux.nothingeven.core.providers.ProviderError

/*
 * The turn model Even AI runs on: one flow per turn, tools given per turn (each turn has its own cards). The
 * :core:providers types are adapted to it: `forTurns()` (ProviderLlm.kt) for a chat model, [LinkedAssistant]
 * for lapin, whose tools are declared once per link and whose confirmations are a method call.
 */

data class ToolCall(val id: String, val name: String, val args: ToolArgs)

sealed interface ChatMessage {
    data class System(val text: String) : ChatMessage
    data class User(val text: String) : ChatMessage
    data class Assistant(val text: String, val calls: List<ToolCall> = emptyList()) : ChatMessage
    data class ToolResult(val callId: String, val text: String) : ChatMessage
}

data class ChatRequest(val messages: List<ChatMessage>, val tools: List<ToolSpec> = emptyList())

sealed interface ChatDelta {
    data class Text(val text: String) : ChatDelta
    data class Call(val call: ToolCall) : ChatDelta
    data class Failed(val error: ProviderError) : ChatDelta
}

/** OpenAI-compatible chat completions, streamed; the flow ends with the answer or a failure. */
interface LlmProvider {
    fun chat(request: ChatRequest): Flow<ChatDelta>
}

enum class AssistantFailure { Unreachable, NothingHeard, SpeechServer, AiServer, Audio }

/** What a backend reports during one turn. Ends with [Done] or [Failed]. */
sealed interface AssistantEvent {
    /** The wearer's words so far; [final] once speech recognition is done. */
    data class Question(val text: String, val final: Boolean) : AssistantEvent

    data object Thinking : AssistantEvent

    /** The next piece of the answer. */
    data class Answer(val chunk: String) : AssistantEvent

    /** The backend's own voice for the answer (lapin); without it the feature may speak the text itself. */
    data class Voice(val pcm: Flow<PcmChunk>) : AssistantEvent

    /** The backend wants a yes or no before it acts; never completing [answer] lets the backend time out. */
    data class Confirm(val summary: String, val tool: String, val answer: CompletableDeferred<Boolean>) : AssistantEvent

    data class Failed(val failure: AssistantFailure, val detail: String) : AssistantEvent

    /** [followUp]: listen again for the next sentence (lapin `session_end.follow_up`). */
    data class Done(val followUp: Boolean = false) : AssistantEvent
}

/** Who answers Even AI: our pipeline, lapin (PLAN §2.1), later an offline one. */
interface AssistantBackend {
    /** A spoken turn: [mic] ends when the glasses or the wearer say speech is over. */
    fun session(trigger: AiTrigger, mic: Flow<Pcm16k>, tools: DeviceTools): Flow<AssistantEvent>

    /** A typed turn: a confirmed suggestion, or the phone's test question. */
    fun ask(question: String, tools: DeviceTools): Flow<AssistantEvent>
}
