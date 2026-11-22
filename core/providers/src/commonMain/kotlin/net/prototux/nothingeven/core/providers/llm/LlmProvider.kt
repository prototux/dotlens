package net.prototux.nothingeven.core.providers.llm

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult

enum class Role { System, User, Assistant, Tool }

/** [toolCalls] on an assistant message that called tools; [toolCallId] on the [Role.Tool] message answering one. */
data class ChatMessage(
    val role: Role,
    val content: String?,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
)

/** A function the model may call; [parameters] is a JSON Schema object. */
data class ToolSpec(val name: String, val description: String, val parameters: JsonObject)

/** [arguments] is the model's raw JSON text: models do emit invalid JSON, so the caller parses it. */
data class ToolCall(val id: String, val name: String, val arguments: String)

/** Null fields use the provider's settings. */
data class ChatRequest(
    val messages: List<ChatMessage>,
    val tools: List<ToolSpec> = emptyList(),
    val temperature: Double? = null,
    val maxTokens: Int? = null,
)

sealed interface ChatDelta {
    /** The next piece of the answer, in order. Reasoning ("thinking") text is never emitted. */
    data class Text(val text: String) : ChatDelta

    /** Every tool call of the answer, complete; emitted once, before [Done]. */
    data class ToolCalls(val calls: List<ToolCall>) : ChatDelta

    /** The last element of a successful stream; [finishReason] as the server sent it (`stop`, `length`, `tool_calls`). */
    data class Done(val finishReason: String?) : ChatDelta

    /** The last element of a failed stream; text already emitted stays valid. */
    data class Failed(val error: ProviderError) : ChatDelta
}

interface LlmProvider : Provider {
    /** A cold stream: collecting it sends the request. It always ends with [ChatDelta.Done] or [ChatDelta.Failed]. */
    fun chat(r: ChatRequest): Flow<ChatDelta>

    companion object Kind : ProviderKind<LlmProvider>("llm")
}

/** The whole answer text, for callers that do not stream (translation, summaries). */
suspend fun LlmProvider.complete(r: ChatRequest): ProviderResult<String> {
    val text = StringBuilder()
    var failure: ProviderError? = null
    chat(r).collect {
        when (it) {
            is ChatDelta.Text -> text.append(it.text)
            is ChatDelta.Failed -> failure = it.error
            is ChatDelta.ToolCalls, is ChatDelta.Done -> Unit
        }
    }
    return failure?.let { ProviderResult.Failed(it) } ?: ProviderResult.Ok(text.toString().trim())
}
