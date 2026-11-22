package net.prototux.nothingeven.core.providers.search

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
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
import net.prototux.nothingeven.core.providers.settings.SettingError
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [url] is the instance (`https://searx.example`, searched at `/search?q=…&format=json`) or a template with
 * `{q}` where the URL-encoded query goes (`https://searx.example/search?q={q}&format=json&categories=news`).
 */
data class SearxngConfig(val url: String, val language: String, val timeout: Duration)

/** SearXNG's JSON API. The instance must allow it: `search.formats` in `settings.yml` has to list `json`. */
class SearxngSearch(private val cfg: SearxngConfig, private val http: HttpClient) : SearchProvider, ConnectionTest {
    private val host = redact(cfg.url)

    override suspend fun search(q: String, n: Int): ProviderResult<List<SearchHit>> {
        if (q.isBlank() || n <= 0) return ProviderResult.Ok(emptyList())
        return guarded(host) {
            val response = http.get(queryUrl(q)) { timeout { requestTimeoutMillis = cfg.timeout.inWholeMilliseconds } }
            if (response.status.value == FORBIDDEN) {
                return@guarded ProviderResult.Failed(
                    ProviderError.Http(FORBIDDEN, "$host refuses JSON: add json to search.formats in its settings.yml"),
                )
            }
            if (!response.status.isSuccess()) return@guarded response.httpError()
            val results = parseJson(response.bodyAsText()).obj()?.get("results").arr()
                ?: return@guarded ProviderResult.Failed(ProviderError.BadResponse("$host: no results list"))
            ProviderResult.Ok(
                results.mapNotNull { r ->
                    val o = r.obj() ?: return@mapNotNull null
                    val url = o["url"].str() ?: return@mapNotNull null
                    SearchHit(o["title"].str().orEmpty().ifBlank { url }, url, o["content"].str().orEmpty().trim())
                }.take(n),
            )
        }
    }

    override suspend fun testConnection(): ProviderResult<String> = when (val r = search(PROBE_QUERY, 1)) {
        is ProviderResult.Failed -> r
        is ProviderResult.Ok -> ProviderResult.Ok("$host answered with ${r.value.size} result(s)")
    }

    internal fun queryUrl(q: String): String {
        val encoded = q.encodeURLParameter()
        if (TEMPLATE_SLOT in cfg.url) return cfg.url.replace(TEMPLATE_SLOT, encoded)
        val lang = if (cfg.language.isBlank()) "" else "&language=${cfg.language.encodeURLParameter()}"
        return cfg.url.trim().trimEnd('/') + "/search?q=$encoded&format=json$lang"
    }

    internal companion object {
        const val TEMPLATE_SLOT = "{q}"
        const val FORBIDDEN = 403
        const val PROBE_QUERY = "weather"
    }
}

object SearxngFactory : ProviderFactory<SearxngConfig, SearchProvider> {
    override val kind: ProviderKind<SearchProvider> = SearchProvider
    override val id = "searxng"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField(
                "url", SettingType.Url, "Server", required = true,
                help = "https://searx.example, or a URL with {q} where the query goes",
            ),
            SettingField("language", SettingType.Text, "Language", default = SettingValue.Text(""), help = "Empty = the instance default"),
            SettingField("timeout", SettingType.Real, "Timeout (s)", default = SettingValue.Real(15.0), range = 1.0..120.0),
        ),
        checks = listOf(::slotInQuery),
    )

    override fun config(values: SettingValues) =
        SearxngConfig(values.text("url"), values.text("language"), values.real("timeout").seconds)

    override fun create(cfg: SearxngConfig, http: HttpFactory): SearchProvider =
        SearxngSearch(cfg, http.client(FeatureId("provider:search/$id")) { install(HttpTimeout) })

    /** `{q}` before the `?` would put the query in the host or path, where encoding rules differ. */
    private fun slotInQuery(v: SettingValues): SettingError? {
        val url = v.text("url")
        val slot = url.indexOf(SearxngSearch.TEMPLATE_SLOT)
        val query = url.indexOf('?')
        return if (slot < 0 || query in 0 until slot) null else SettingError("url", "Put {q} in the query part, after the ?")
    }
}
