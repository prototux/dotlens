package net.prototux.nothingeven.core.providers.llm

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import net.prototux.nothingeven.core.providers.http.arr
import net.prototux.nothingeven.core.providers.http.int
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.str

/** The `/v1/chat/completions` body. */
internal fun chatBody(cfg: OpenAiChatConfig, r: ChatRequest, stream: Boolean): JsonObject = buildJsonObject {
    put("model", cfg.endpoint.model)
    put("stream", stream)
    putJsonArray("messages") { r.messages.forEach { add(it.toJson()) } }
    (r.temperature ?: cfg.temperature)?.let { put("temperature", it) }
    (r.maxTokens ?: cfg.maxTokens)?.let { put("max_tokens", it) }
    if (r.tools.isNotEmpty()) {
        putJsonArray("tools") {
            r.tools.forEach { tool ->
                addJsonObject {
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", tool.name)
                        put("description", tool.description)
                        put("parameters", tool.parameters)
                    }
                }
            }
        }
    }
    // v1: "thinking" models (Qwen3, any llama.cpp thinking template) spend the budget on reasoning and stream no
    // content, which the glasses show as an empty answer. llama.cpp and vLLM honour this switch; other servers
    // ignore an unknown field.
    if (!cfg.enableThinking) putJsonObject("chat_template_kwargs") { put("enable_thinking", false) }
}

private fun ChatMessage.toJson(): JsonObject = buildJsonObject {
    put("role", role.name.lowercase())
    // An assistant message that only called tools carries `content: null`.
    put("content", content)
    if (toolCalls.isNotEmpty()) {
        putJsonArray("tool_calls") {
            toolCalls.forEach { call ->
                addJsonObject {
                    put("id", call.id)
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", call.name)
                        put("arguments", call.arguments)
                    }
                }
            }
        }
    }
    toolCallId?.let { put("tool_call_id", it) }
}

/**
 * Folds the deltas of one streamed answer. Tool calls arrive in pieces keyed by `index`: the first piece has the
 * id and name, the others append to `arguments`.
 */
internal class ChatStreamState {
    private val calls = mutableMapOf<Int, PartialCall>()
    var sawContent = false
        private set
    var sawReasoning = false
        private set
    var finishReason: String? = null
        private set

    private class PartialCall(var id: String = "", var name: String = "", val arguments: StringBuilder = StringBuilder())

    /** The content piece of one chunk (`choices[0].delta`), or null. */
    fun chunk(root: JsonElement): String? {
        val choice = root.obj()?.get("choices").arr()?.firstOrNull().obj() ?: return null
        choice["finish_reason"].str()?.let { finishReason = it }
        val delta = choice["delta"].obj() ?: choice["message"].obj() ?: return null
        if (!delta["reasoning_content"].str().isNullOrEmpty() || !delta["reasoning"].str().isNullOrEmpty()) sawReasoning = true
        delta["tool_calls"].arr()?.forEachIndexed { position, element -> toolPiece(position, element) }
        val content = delta["content"].str()
        if (content.isNullOrEmpty()) return null
        sawContent = true
        return content
    }

    private fun toolPiece(position: Int, element: JsonElement) {
        val piece = element.obj() ?: return
        // Non-streamed messages have no index; their position in the array is the index.
        val call = calls.getOrPut(piece["index"].int() ?: position) { PartialCall() }
        piece["id"].str()?.takeIf { it.isNotEmpty() }?.let { call.id = it }
        val function = piece["function"].obj() ?: return
        function["name"].str()?.takeIf { it.isNotEmpty() }?.let { call.name = it }
        // A few servers send the arguments as an object instead of JSON text.
        val arguments = function["arguments"]
        (arguments.obj()?.toString() ?: arguments.str())?.let { call.arguments.append(it) }
    }

    /** Complete calls; one without a name cannot be run and is dropped. A missing id gets a stable one. */
    fun toolCalls(): List<ToolCall> = calls.entries.sortedBy { it.key }.filter { it.value.name.isNotEmpty() }.map { (index, c) ->
        ToolCall(c.id.ifEmpty { "call_$index" }, c.name, c.arguments.toString().ifEmpty { "{}" })
    }

    /** v1 `ModelBudgetError`: all tokens went into reasoning and none into the answer. */
    fun spentOnThinking(): Boolean = !sawContent && sawReasoning && finishReason == "length" && calls.isEmpty()
}

/** `{"error": {"message": ...}}` (OpenAI, llama.cpp) or `{"error": "..."}` (some proxies), inside a stream or as a body. */
internal fun errorMessage(root: JsonElement): String? {
    val error = root.obj()?.get("error") ?: return null
    return error.obj()?.get("message").str() ?: error.str() ?: "error"
}
