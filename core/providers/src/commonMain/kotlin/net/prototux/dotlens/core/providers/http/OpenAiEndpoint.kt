package net.prototux.nothingeven.core.providers.http

import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One OpenAI-compatible server (OpenAI, LocalAI, vLLM, llama.cpp server, Ollama `/v1`, speaches, LiteLLM...).
 * v1 `EndpointCfg`: `base_url`, `api_key`, `model`, `timeout`.
 */
data class OpenAiEndpoint(
    val baseUrl: String,
    val apiKey: String?,
    val model: String,
    val timeout: Duration = DEFAULT_TIMEOUT,
) {
    /** The URL of [path] (`chat/completions`, `audio/speech`...) under this server's API root. */
    fun url(path: String): String = apiRoot(baseUrl) + "/" + path.trimStart('/')

    /** Scheme and host, for messages. */
    val target: String get() = redact(baseUrl)

    override fun toString(): String = "OpenAiEndpoint($target, model=$model, key=${if (apiKey == null) "none" else "set"})"

    companion object {
        val DEFAULT_TIMEOUT: Duration = 60.seconds
    }
}

/** Endpoints a user may have pasted whole instead of the base; [apiRoot] strips them. */
private val ENDPOINT_TAILS = listOf(
    "chat/completions", "audio/transcriptions", "audio/translations", "audio/speech", "models",
)

/**
 * Ported from evenapp v1 `backends/openai_compat.py` `_url`: people write the server as `http://host:12000`,
 * `http://host:12000/v1` or the full `http://host:12000/v1/chat/completions`. A bare host gets `/v1` (where every
 * OpenAI-compatible server puts its API); a base with its own path is taken literally. Unlike v1, a pasted
 * endpoint is stripped back to its root, so one URL serves the chat and the `models` probe.
 */
internal fun apiRoot(base: String): String {
    var b = base.trim().trimEnd('/')
    ENDPOINT_TAILS.firstOrNull { b.endsWith("/$it") }?.let { b = b.removeSuffix("/$it") }
    val afterScheme = b.indexOf("://").let { if (it < 0) 0 else it + 3 }
    return if (b.indexOf('/', afterScheme) < 0) "$b/v1" else b
}

/** Bearer key (when set) and the request timeout. */
internal fun HttpRequestBuilder.openAi(endpoint: OpenAiEndpoint, streaming: Boolean = false) {
    endpoint.apiKey?.let { header(HttpHeaders.Authorization, "Bearer $it") }
    timeout {
        // A stream may last longer than any fixed bound; it fails when the server goes quiet instead.
        if (streaming) socketTimeoutMillis = endpoint.timeout.inWholeMilliseconds
        else requestTimeoutMillis = endpoint.timeout.inWholeMilliseconds
        connectTimeoutMillis = CONNECT_TIMEOUT.inWholeMilliseconds
    }
}

private val CONNECT_TIMEOUT = 10.seconds

/** The settings every OpenAI-compatible provider has; keys follow v1 (`base_url`, `api_key`, `model`, `timeout`). */
internal fun openAiFields(defaultModel: String, defaultBase: String? = null): List<SettingField> = listOf(
    SettingField(
        "base_url", SettingType.Url, "Server",
        default = defaultBase?.let { SettingValue.Text(it) },
        required = defaultBase == null,
        help = "http://host:port, http://host:port/v1 or the full endpoint URL",
    ),
    SettingField("api_key", SettingType.Secret, "API key", help = "Sent as a Bearer token; many self-hosted servers need none"),
    SettingField("model", SettingType.Text, "Model", default = SettingValue.Text(defaultModel)),
    SettingField(
        "timeout", SettingType.Real, "Timeout (s)",
        default = SettingValue.Real(OpenAiEndpoint.DEFAULT_TIMEOUT.inWholeSeconds.toDouble()), range = 1.0..600.0,
    ),
)

internal fun SettingValues.openAiEndpoint(): OpenAiEndpoint = OpenAiEndpoint(
    baseUrl = text("base_url"),
    apiKey = textOrNull("api_key")?.takeIf { it.isNotBlank() },
    model = text("model"),
    timeout = real("timeout").seconds,
)
