package net.prototux.nothingeven.core.features.evenai.backend

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transform
import net.prototux.nothingeven.core.features.evenai.tools.ToolArgs
import net.prototux.nothingeven.core.features.evenai.tools.ToolSpec
import net.prototux.nothingeven.core.features.evenai.tools.parametersSchema
import net.prototux.nothingeven.core.providers.llm.ChatDelta as ProviderDelta
import net.prototux.nothingeven.core.providers.llm.ChatMessage as ProviderMessage
import net.prototux.nothingeven.core.providers.llm.ChatRequest as ProviderRequest
import net.prototux.nothingeven.core.providers.llm.LlmProvider as ProviderLlm
import net.prototux.nothingeven.core.providers.llm.Role
import net.prototux.nothingeven.core.providers.llm.ToolCall as ProviderCall
import net.prototux.nothingeven.core.providers.llm.ToolSpec as ProviderSpec

/** A configured :core:providers chat model as the pipeline's [LlmProvider]. */
fun ProviderLlm.forTurns(): LlmProvider = ProviderLlmAdapter(this)

private class ProviderLlmAdapter(private val llm: ProviderLlm) : LlmProvider {
    override fun chat(request: ChatRequest): Flow<ChatDelta> =
        llm.chat(ProviderRequest(request.messages.map(::message), request.tools.map(::spec))).transform { d ->
            when (d) {
                is ProviderDelta.Text -> emit(ChatDelta.Text(d.text))
                is ProviderDelta.ToolCalls -> d.calls.forEach { emit(ChatDelta.Call(ToolCall(it.id, it.name, ToolArgs.parse(it.arguments)))) }
                is ProviderDelta.Failed -> emit(ChatDelta.Failed(d.error))
                is ProviderDelta.Done -> Unit
            }
        }

    private fun message(m: ChatMessage): ProviderMessage = when (m) {
        is ChatMessage.System -> ProviderMessage(Role.System, m.text)
        is ChatMessage.User -> ProviderMessage(Role.User, m.text)
        is ChatMessage.Assistant -> ProviderMessage(
            Role.Assistant,
            m.text.ifEmpty { null },
            m.calls.map { ProviderCall(it.id, it.name, it.args.toJson().toString()) },
        )
        is ChatMessage.ToolResult -> ProviderMessage(Role.Tool, m.text, toolCallId = m.callId)
    }

    private fun spec(s: ToolSpec) = ProviderSpec(s.name, s.description, s.parametersSchema())
}
