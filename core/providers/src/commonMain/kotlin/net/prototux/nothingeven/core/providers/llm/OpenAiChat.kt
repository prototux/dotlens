package net.prototux.nothingeven.core.providers.llm

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.accept
import io.ktor.client.request.get
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerializationException
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.OpenAiEndpoint
import net.prototux.nothingeven.core.providers.http.arr
import net.prototux.nothingeven.core.providers.http.guarded
import net.prototux.nothingeven.core.providers.http.httpError
import net.prototux.nothingeven.core.providers.http.networkError
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.openAi
import net.prototux.nothingeven.core.providers.http.openAiEndpoint
import net.prototux.nothingeven.core.providers.http.openAiFields
import net.prototux.nothingeven.core.providers.http.parseJson
import net.prototux.nothingeven.core.providers.http.readSseData
import net.prototux.nothingeven.core.providers.http.str
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.coroutines.cancellation.CancellationException

/** v1 `[llm]`: `temperature`, `max_tokens`, `stream`, `enable_thinking` (default off, see [chatBody]). */
data class OpenAiChatConfig(
    val endpoint: OpenAiEndpoint,
    val temperature: Double?,
    val maxTokens: Int?,
    val stream: Boolean = true,
    val enableThinking: Boolean = false,
)

/**
 * `POST /v1/chat/completions` with SSE streaming deltas and tool calls. Ported from evenapp v1
 * `backends/openai_compat.py` `Chat.stream`: a server that ignores `stream` and answers with one JSON body is
 * read as a single chunk; reasoning deltas are never shown.
 */
class OpenAiChat(private val cfg: OpenAiChatConfig, private val http: HttpClient) : LlmProvider, ConnectionTest {
    private val target = cfg.endpoint.target

    override fun chat(r: ChatRequest): Flow<ChatDelta> = flow {
        try {
            http.preparePost(cfg.endpoint.url("chat/completions")) {
                openAi(cfg.endpoint, streaming = cfg.stream)
                contentType(ContentType.Application.Json)
                if (cfg.stream) accept(ContentType.Text.EventStream)
                setBody(chatBody(cfg, r, cfg.stream).toString())
            }.execute { response -> answer(response) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SerializationException) {
            emit(ChatDelta.Failed(ProviderError.BadResponse("$target: not JSON")))
        } catch (e: Exception) {
            emit(ChatDelta.Failed(networkError(target, e)))
        }
    }

    private suspend fun FlowCollector<ChatDelta>.answer(response: HttpResponse) {
        if (!response.status.isSuccess()) {
            emit(ChatDelta.Failed(response.httpError().error))
            return
        }
        val state = ChatStreamState()
        val type = response.contentType()
        if (type != null && type.match(ContentType.Text.EventStream)) {
            var failed: String? = null
            response.bodyAsChannel().readSseData { data ->
                if (data.trim() == "[DONE]") return@readSseData false
                val root = parseJson(data)
                failed = errorMessage(root)
                state.chunk(root)?.let { emit(ChatDelta.Text(it)) }
                failed == null
            }
            failed?.let { emit(ChatDelta.Failed(ProviderError.BadResponse("$target: $it"))); return }
        } else {
            val root = parseJson(response.bodyAsText())
            errorMessage(root)?.let { emit(ChatDelta.Failed(ProviderError.BadResponse("$target: $it"))); return }
            state.chunk(root)?.trim()?.let { emit(ChatDelta.Text(it)) }
        }
        finish(state)
    }

    private suspend fun FlowCollector<ChatDelta>.finish(state: ChatStreamState) {
        if (state.spentOnThinking()) {
            val budget = cfg.maxTokens?.let { "all $it" } ?: "all its"
            emit(
                ChatDelta.Failed(
                    ProviderError.BadResponse(
                        "the model used $budget tokens on thinking and never answered " +
                            "(turn \"Thinking\" off, or raise the token limit)",
                    ),
                ),
            )
            return
        }
        state.toolCalls().takeIf { it.isNotEmpty() }?.let { emit(ChatDelta.ToolCalls(it)) }
        emit(ChatDelta.Done(state.finishReason))
    }

    /** `GET /v1/models`, and whether the configured model is among them (llama.cpp lists the file name). */
    override suspend fun testConnection(): ProviderResult<String> = guarded(target) {
        val response = http.get(cfg.endpoint.url("models")) { openAi(cfg.endpoint) }
        if (!response.status.isSuccess()) return@guarded response.httpError()
        val ids = parseJson(response.bodyAsText()).obj()?.get("data").arr()
            ?.mapNotNull { it.obj()?.get("id").str() }
            ?: return@guarded ProviderResult.Failed(ProviderError.BadResponse("$target: no model list"))
        val model = cfg.endpoint.model
        when {
            model in ids -> ProviderResult.Ok("$model is available on $target")
            ids.isEmpty() -> ProviderResult.Ok("$target answered (it lists no models)")
            else -> ProviderResult.Failed(
                ProviderError.BadResponse("$target does not list $model; it has ${ids.take(MODELS_SHOWN).joinToString()}"),
            )
        }
    }

    private companion object {
        const val MODELS_SHOWN = 8
    }
}

object OpenAiChatFactory : ProviderFactory<OpenAiChatConfig, LlmProvider> {
    override val kind: ProviderKind<LlmProvider> = LlmProvider
    override val id = "openai"
    override val evenCloud = false
    override val schema = SettingsSchema(
        openAiFields(defaultModel = "gpt-4o-mini") + listOf(
            SettingField("temperature", SettingType.Real, "Temperature", default = SettingValue.Real(0.4), range = 0.0..2.0),
            SettingField("max_tokens", SettingType.Integer, "Token limit", default = SettingValue.Integer(600), range = 1.0..1_000_000.0),
            SettingField("stream", SettingType.Flag, "Stream the answer", default = SettingValue.Flag(true)),
            SettingField(
                "enable_thinking", SettingType.Flag, "Thinking", default = SettingValue.Flag(false),
                help = "Off asks llama.cpp/vLLM to skip reasoning: thinking models otherwise answer nothing on short budgets",
            ),
        ),
    )

    override fun config(values: SettingValues) = OpenAiChatConfig(
        endpoint = values.openAiEndpoint(),
        temperature = values.real("temperature"),
        maxTokens = values.int("max_tokens").toInt(),
        stream = values.flag("stream"),
        enableThinking = values.flag("enable_thinking"),
    )

    override fun create(cfg: OpenAiChatConfig, http: HttpFactory): LlmProvider =
        OpenAiChat(cfg, http.client(FeatureId("provider:llm/$id")) { install(HttpTimeout) })
}
