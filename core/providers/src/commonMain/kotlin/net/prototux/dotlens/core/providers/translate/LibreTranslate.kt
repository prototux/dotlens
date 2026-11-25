package net.prototux.nothingeven.core.providers.translate

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.arr
import net.prototux.nothingeven.core.providers.http.guarded
import net.prototux.nothingeven.core.providers.http.httpError
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.parseJson
import net.prototux.nothingeven.core.providers.http.redact
import net.prototux.nothingeven.core.providers.http.str
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

data class LibreTranslateConfig(val baseUrl: String, val apiKey: String?, val source: String, val target: String, val timeout: Duration) {
    override fun toString(): String =
        "LibreTranslateConfig(${redact(baseUrl)}, $source->$target, key=${if (apiKey == null) "none" else "set"}, timeout=$timeout)"
}

/** A LibreTranslate server: `POST /translate` `{q, source, target, format, api_key}` -> `{translatedText}`. */
class LibreTranslate(private val cfg: LibreTranslateConfig, private val http: HttpClient) : TranslateProvider, ConnectionTest {
    private val base = cfg.baseUrl.trim().trimEnd('/')
    private val host = redact(base)

    override suspend fun translate(text: String, source: String?, target: String?): ProviderResult<String> {
        if (text.isBlank()) return ProviderResult.Ok("")
        val from = source ?: cfg.source
        val to = languageCode(target ?: cfg.target)
            ?: return ProviderResult.Failed(ProviderError.BadResponse("unknown language ${target ?: cfg.target}: use a code like en"))
        val body = buildJsonObject {
            put("q", text)
            put("source", if (isAuto(from)) "auto" else languageCode(from) ?: from)
            put("target", to)
            put("format", "text")
            cfg.apiKey?.let { put("api_key", it) }
        }
        return guarded(host) {
            val response = http.post("$base/translate") {
                limits()
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
            if (!response.status.isSuccess()) return@guarded response.httpError()
            parseJson(response.bodyAsText()).obj()?.get("translatedText").str()?.let { ProviderResult.Ok(it) }
                ?: ProviderResult.Failed(ProviderError.BadResponse("$host: no translatedText"))
        }
    }

    /** `GET /languages`: needs no key, so a key problem shows on the first translation instead. */
    override suspend fun testConnection(): ProviderResult<String> = guarded(host) {
        val response = http.get("$base/languages") { limits() }
        if (!response.status.isSuccess()) return@guarded response.httpError()
        val codes = parseJson(response.bodyAsText()).arr()?.mapNotNull { it.obj()?.get("code").str() }
            ?: return@guarded ProviderResult.Failed(ProviderError.BadResponse("$host: no language list"))
        ProviderResult.Ok("$host offers ${codes.size} languages")
    }

    private fun HttpRequestBuilder.limits() = timeout { requestTimeoutMillis = cfg.timeout.inWholeMilliseconds }
}

object LibreTranslateFactory : ProviderFactory<LibreTranslateConfig, TranslateProvider> {
    override val kind: ProviderKind<TranslateProvider> = TranslateProvider
    override val id = "libretranslate"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("base_url", SettingType.Url, "Server", required = true),
            SettingField("api_key", SettingType.Secret, "API key", help = "Only if the server requires one"),
            SettingField("source_lang", SettingType.Text, "From", default = SettingValue.Text("auto")),
            SettingField("target_lang", SettingType.Text, "To", default = SettingValue.Text("en")),
            SettingField("timeout", SettingType.Real, "Timeout (s)", default = SettingValue.Real(30.0), range = 1.0..600.0),
        ),
    )

    override fun config(values: SettingValues) = LibreTranslateConfig(
        baseUrl = values.text("base_url"),
        apiKey = values.textOrNull("api_key")?.takeIf { it.isNotBlank() },
        source = values.text("source_lang"),
        target = values.text("target_lang"),
        timeout = values.real("timeout").seconds,
    )

    override fun create(cfg: LibreTranslateConfig, http: HttpFactory): TranslateProvider =
        LibreTranslate(cfg, http.client(FeatureId("provider:translate/$id")) { install(HttpTimeout) })
}
