package net.prototux.nothingeven.core.providers.search

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.booleanOrNull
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
import net.prototux.nothingeven.core.providers.http.prim
import net.prototux.nothingeven.core.providers.http.redact
import net.prototux.nothingeven.core.providers.http.str
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** [url] is the OpenSERP server (`http://openserp.lan:7000`); [engine] one of [OpenSerpFactory.ENGINES]. */
data class OpenSerpConfig(val url: String, val engine: String, val language: String, val timeout: Duration)

/**
 * OpenSERP (karust/openserp, MIT, decision D31): `GET /<engine>/search?text=…&limit=…[&lang=…]`. The answer is
 * read in both shapes seen in its README: 2.x `{"results": [{"title","url","snippet","type"}]}` and the older bare
 * array of `{"title","url","description","ad"}`. Ads are dropped. Neither shape is verified against a live server.
 */
class OpenSerpSearch(private val cfg: OpenSerpConfig, private val http: HttpClient) : SearchProvider, ConnectionTest {
    private val host = redact(cfg.url)

    override suspend fun search(q: String, n: Int): ProviderResult<List<SearchHit>> {
        if (q.isBlank() || n <= 0) return ProviderResult.Ok(emptyList())
        return guarded(host) {
            val response = http.get(cfg.url.trim().trimEnd('/') + "/${cfg.engine}/search") {
                parameter("text", q)
                parameter("limit", n)
                if (cfg.language.isNotBlank()) parameter("lang", cfg.language)
                timeout { requestTimeoutMillis = cfg.timeout.inWholeMilliseconds }
            }
            if (!response.status.isSuccess()) return@guarded response.httpError()
            val root = parseJson(response.bodyAsText())
            val results = (root.arr() ?: root.obj()?.get("results").arr())
                ?: return@guarded ProviderResult.Failed(ProviderError.BadResponse("$host: no results list"))
            ProviderResult.Ok(results.mapNotNull(::hit).take(n))
        }
    }

    override suspend fun testConnection(): ProviderResult<String> = when (val r = search(PROBE_QUERY, 1)) {
        is ProviderResult.Failed -> r
        is ProviderResult.Ok -> ProviderResult.Ok("$host (${cfg.engine}) answered with ${r.value.size} result(s)")
    }

    private fun hit(e: JsonElement): SearchHit? {
        val o = e.obj() ?: return null
        val url = o["url"].str() ?: return null
        if (o["ad"].prim()?.booleanOrNull == true || o["type"].str() == "ad") return null
        val snippet = (o["snippet"].str() ?: o["description"].str()).orEmpty().trim()
        return SearchHit(o["title"].str().orEmpty().ifBlank { url }, url, snippet)
    }

    private companion object {
        const val PROBE_QUERY = "weather"
    }
}

object OpenSerpFactory : ProviderFactory<OpenSerpConfig, SearchProvider> {
    /** OpenSERP's engine endpoints (README); the multi-engine ones are heavier (several browsers per query). */
    val ENGINES = listOf("google", "bing", "duckduckgo", "yandex", "baidu", "ecosia", "mega", "fast", "any", "balanced")

    override val kind: ProviderKind<SearchProvider> = SearchProvider
    override val id = "openserp"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("url", SettingType.Url, "Server", required = true, help = "http://openserp.example:7000"),
            SettingField("engine", SettingType.Choice, "Engine", default = SettingValue.Text("google"), choices = ENGINES),
            SettingField("language", SettingType.Text, "Language", default = SettingValue.Text(""), help = "EN, DE...; empty = the engine's default"),
            // A real browser renders each result page: slower than SearXNG.
            SettingField("timeout", SettingType.Real, "Timeout (s)", default = SettingValue.Real(30.0), range = 1.0..120.0),
        ),
    )

    override fun config(values: SettingValues) =
        OpenSerpConfig(values.text("url"), values.text("engine"), values.text("language"), values.real("timeout").seconds)

    override fun create(cfg: OpenSerpConfig, http: HttpFactory): SearchProvider =
        OpenSerpSearch(cfg, http.client(FeatureId("provider:search/$id")) { install(HttpTimeout) })
}
