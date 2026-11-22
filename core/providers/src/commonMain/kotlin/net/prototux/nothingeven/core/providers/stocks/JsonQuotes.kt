package net.prototux.nothingeven.core.providers.stocks

import io.ktor.client.HttpClient
import io.ktor.http.encodeURLParameter
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.http.fetchJson
import net.prototux.nothingeven.core.providers.http.num
import net.prototux.nothingeven.core.providers.mergeSources
import net.prototux.nothingeven.core.providers.settings.SettingError
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import net.prototux.nothingeven.core.providers.settings.isHttpUrl

data class JsonQuotesConfig(
    val urlTemplate: String,
    val symbols: List<String>,
    val pricePath: String,
    val changePath: String,
)

/**
 * Quotes from any JSON endpoint, one GET per symbol: `{symbol}` in the URL is replaced by the URL-encoded symbol,
 * and the price and change-percent fields are picked by dotted paths (v1 `stocks.provider = "custom"`:
 * `custom_url`, `custom_price_path`, `custom_change_path`). Prices may be numbers or numeric strings.
 */
class JsonQuotes(private val cfg: JsonQuotesConfig, private val http: HttpClient) : StocksProvider {
    override suspend fun quotes(): ProviderResult<List<Quote>> = mergeSources(cfg.symbols.map { quote(it) })

    private suspend fun quote(symbol: String): ProviderResult<List<Quote>> {
        val url = cfg.urlTemplate.replace(SYMBOL, symbol.encodeURLParameter())
        return when (val r = http.fetchJson(url)) {
            is ProviderResult.Failed -> r
            is ProviderResult.Ok -> {
                val price = pick(r.value, cfg.pricePath).num()
                    ?: return ProviderResult.Failed(ProviderError.BadResponse("$symbol: no number at '${cfg.pricePath}'"))
                ProviderResult.Ok(listOf(Quote(symbol, price, pick(r.value, cfg.changePath).num())))
            }
        }
    }

    companion object {
        const val SYMBOL = "{symbol}"
    }
}

object JsonQuotesFactory : ProviderFactory<JsonQuotesConfig, StocksProvider> {
    override val kind: ProviderKind<StocksProvider> = StocksProvider
    override val id = "json"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField(
                "custom_url", SettingType.Text, "Quote URL", required = true,
                help = "http(s) URL with {symbol}, e.g. https://quotes.example/api/{symbol}",
            ),
            SettingField("symbols", SettingType.TextList, "Symbols", required = true),
            SettingField("custom_price_path", SettingType.Text, "Price field", default = SettingValue.Text("price")),
            SettingField(
                "custom_change_path", SettingType.Text, "Change % field",
                default = SettingValue.Text("change_percent"),
            ),
        ),
        checks = listOf(::templateIsUsable),
    )

    override fun config(values: SettingValues) = JsonQuotesConfig(
        urlTemplate = values.text("custom_url"),
        symbols = values.list("symbols").map { it.trim() }.filter { it.isNotEmpty() },
        pricePath = values.text("custom_price_path"),
        changePath = values.text("custom_change_path"),
    )

    override fun create(cfg: JsonQuotesConfig, http: HttpFactory): StocksProvider =
        JsonQuotes(cfg, http.client(FeatureId("provider:stocks/$id")))

    private fun templateIsUsable(v: SettingValues): SettingError? {
        val url = v.text("custom_url")
        return when {
            !isHttpUrl(url) -> SettingError("custom_url", "Quote URL must start with http:// or https://")
            JsonQuotes.SYMBOL !in url -> SettingError("custom_url", "Quote URL needs {symbol}")
            else -> null
        }
    }
}
