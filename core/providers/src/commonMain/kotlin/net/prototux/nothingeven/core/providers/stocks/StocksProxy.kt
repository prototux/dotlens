package net.prototux.nothingeven.core.providers.stocks

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonObject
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
import net.prototux.nothingeven.core.providers.http.num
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

data class StocksProxyConfig(val url: String, val symbols: List<String>, val timeout: Duration = 15.seconds)

/** One symbol's intraday closes for the dashboard sparkline; [times] are epoch seconds, oldest first. */
data class Intraday(val symbol: String, val times: List<Long>, val closes: List<Double>, val previousClose: Double?)

/**
 * Our own caching proxy (`server/stocks-proxy`, decision D33): Stooq first, yfinance as the fallback, cached on
 * the server so the phone never calls Yahoo. `GET /quote/<sym,sym>` answers every symbol at once; a symbol the
 * proxy could not price is in its `errors` map and becomes a problem of the Ok result.
 */
class StocksProxy(private val cfg: StocksProxyConfig, private val http: HttpClient) : StocksProvider, ConnectionTest {
    private val root = cfg.url.trim().trimEnd('/')
    private val host = redact(root)

    override suspend fun quotes(): ProviderResult<List<Quote>> {
        if (cfg.symbols.isEmpty()) return ProviderResult.Ok(emptyList())
        return guarded(host) {
            val o = when (val r = get("/quote/" + cfg.symbols.joinToString(",") { it.encodeURLPathPart() })) {
                is ProviderResult.Failed -> return@guarded r
                is ProviderResult.Ok -> r.value
            }
            val bySymbol = o["quotes"].arr().orEmpty().mapNotNull { e ->
                val q = e.obj() ?: return@mapNotNull null
                val symbol = q["symbol"].str() ?: return@mapNotNull null
                val price = q["price"].num() ?: return@mapNotNull null
                symbol.uppercase() to Quote(symbol, price, q["change_percent"].num())
            }.toMap()
            val errors = o["errors"].obj().orEmpty()
            // In the configured order; the proxy upper-cases symbols.
            val quotes = cfg.symbols.mapNotNull { bySymbol[it.uppercase()]?.copy(symbol = it) }
            val problems = cfg.symbols.filter { bySymbol[it.uppercase()] == null }.map { s ->
                val why = (errors[s] ?: errors[s.uppercase()]).str() ?: "no quote"
                ProviderError.BadResponse("$s: $why")
            }
            if (quotes.isEmpty() && problems.isNotEmpty()) ProviderResult.Failed(problems.first()) else ProviderResult.Ok(quotes, problems)
        }
    }

    /** [range] and [interval] as the proxy takes them (`1d`, `5d`; `5m`, `15m`, `1h`). */
    suspend fun intraday(symbol: String, range: String = "1d", interval: String = "5m"): ProviderResult<Intraday> = guarded(host) {
        val o = when (val r = get("/intraday/" + symbol.encodeURLPathPart(), "range" to range, "interval" to interval)) {
            is ProviderResult.Failed -> return@guarded r
            is ProviderResult.Ok -> r.value
        }
        val times = o["t"].arr().orEmpty().map { it.num()?.toLong() }
        val closes = o["c"].arr().orEmpty().map { it.num() }
        if (times.size != closes.size || times.any { it == null } || closes.any { it == null }) {
            return@guarded ProviderResult.Failed(ProviderError.BadResponse("$host: $symbol: t and c do not match"))
        }
        ProviderResult.Ok(Intraday(o["symbol"].str() ?: symbol, times.filterNotNull(), closes.filterNotNull(), o["previous_close"].num()))
    }

    override suspend fun testConnection(): ProviderResult<String> = guarded(host) {
        when (val r = get("/health")) {
            is ProviderResult.Failed -> r
            is ProviderResult.Ok -> ProviderResult.Ok("$host: stocks proxy ${r.value["status"].str() ?: "answered"}")
        }
    }

    private suspend fun get(path: String, vararg query: Pair<String, String>): ProviderResult<JsonObject> {
        val response = http.get(root + path) {
            query.forEach { (k, v) -> parameter(k, v) }
            timeout { requestTimeoutMillis = cfg.timeout.inWholeMilliseconds }
        }
        if (!response.status.isSuccess()) return response.httpError()
        return parseJson(response.bodyAsText()).obj()?.let { ProviderResult.Ok(it) }
            ?: ProviderResult.Failed(ProviderError.BadResponse("$host: not a JSON object"))
    }
}

object StocksProxyFactory : ProviderFactory<StocksProxyConfig, StocksProvider> {
    override val kind: ProviderKind<StocksProvider> = StocksProvider
    override val id = "stocks_proxy"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("proxy_url", SettingType.Url, "Proxy", required = true, help = "Our stocks proxy, e.g. http://stocks.lan:8765"),
            SettingField("symbols", SettingType.TextList, "Symbols", required = true),
            SettingField("timeout", SettingType.Real, "Timeout (s)", default = SettingValue.Real(15.0), range = 1.0..120.0),
        ),
    )

    override fun config(values: SettingValues) = StocksProxyConfig(
        url = values.text("proxy_url"),
        symbols = values.list("symbols").map { it.trim() }.filter { it.isNotEmpty() },
        timeout = values.real("timeout").seconds,
    )

    override fun create(cfg: StocksProxyConfig, http: HttpFactory): StocksProvider =
        StocksProxy(cfg, http.client(FeatureId("provider:stocks/$id")) { install(HttpTimeout) })
}
