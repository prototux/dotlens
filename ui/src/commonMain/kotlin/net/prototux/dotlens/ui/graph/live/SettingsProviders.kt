package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.BuildResult
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.Providers
import net.prototux.nothingeven.core.providers.calendar.CalendarProvider
import net.prototux.nothingeven.core.providers.news.NewsProvider
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.stocks.StocksProvider
import net.prototux.nothingeven.core.providers.weather.WeatherProvider
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.WidgetKind
import kotlin.concurrent.Volatile

/**
 * The dashboard's providers as config.toml picks them, rebuilt when the picks or their sections change. Their
 * clients are opened on behalf of the dashboard feature ([FeatureHttp]), so its Even-cloud toggle applies. A
 * provider whose settings are incomplete (Open-Meteo without a location) is left out and logged once per
 * rebuild; the dashboard then shows that widget as unavailable.
 *
 * API keys are not passed yet: providers are built synchronously and the SecretStore is suspending.
 */
class SettingsProviders(
    private val config: StateFlow<AppConfig>,
    private val registry: ProviderRegistry,
    http: HttpFactory,
    private val log: (String) -> Unit = {},
) : Providers {
    private val http = FeatureHttp(Feature.Dashboard.id, http)

    private class Built(val key: Any, val set: ProviderSet)

    @Volatile
    private var built: Built? = null

    override fun <P : Provider> all(kind: ProviderKind<P>): List<P> = current().all(kind)

    private fun current(): ProviderSet {
        val c = config.value
        val key = listOf(c.dashboard, c.weather, c.news, c.stocks, c.calendar, c.dashboardMayUseEvenCloud())
        built?.takeIf { it.key == key }?.let { return it.set }
        return build(c).also { built = Built(key, it) }
    }

    private fun build(c: AppConfig): ProviderSet {
        val out = ProviderSet.Builder()
        val settings = c.toSettings()
        for (widget in settings.dashboard.widgets.filter { it.enabled }) {
            val kind = widget.kind.providerKind
            val id = PROVIDER_IDS[widget.provider]
            val factory = id?.let { registry.find(kind, it, c.dashboardMayUseEvenCloud()) }
            if (factory == null) {
                log("dashboard: ${widget.kind.label} provider '${widget.provider}' is not available in this build")
                continue
            }
            when (val r = factory.build(rawSettings(factory.id, c), http)) {
                is BuildResult.Built -> out.addAny(kind, r.provider)
                is BuildResult.Invalid ->
                    log("dashboard: ${widget.kind.label} provider '${factory.id}' needs ${r.errors.joinToString { it.key }}")
            }
        }
        return out.build()
    }

    /** A provider's settings from its config section; unset values are left out so its defaults apply. */
    private fun rawSettings(factoryId: String, c: AppConfig): Map<String, SettingValue> = buildMap {
        fun text(key: String, value: String) = value.trim().takeIf { it.isNotEmpty() }?.let { put(key, SettingValue.Text(it)) }
        fun real(key: String, value: Double?) = value?.let { put(key, SettingValue.Real(it)) }
        fun list(key: String, values: List<String>) = values.takeIf { it.isNotEmpty() }?.let { put(key, SettingValue.TextList(it)) }
        when (factoryId) {
            "open_meteo" -> {
                text("base_url", c.weather.baseUrl)
                real("latitude", c.weather.lat)
                real("longitude", c.weather.lon)
                text("location_name", c.weather.city)
            }
            "openweather" -> {
                text("base_url", c.weather.baseUrl)
                text("city", c.weather.city)
                real("lat", c.weather.lat)
                real("lon", c.weather.lon)
                text("lang", c.weather.lang)
            }
            "rss" -> {
                list("feeds", c.news.feeds)
                put("max_items", SettingValue.Integer(c.news.maxItems.toLong()))
            }
            "ics" -> list("ics_urls", c.calendar.icsUrls)
            "stocks_proxy" -> {
                text("proxy_url", c.stocks.proxyUrl)
                list("symbols", c.stocks.symbols)
            }
            "json" -> {
                text("custom_url", c.stocks.customUrl)
                list("symbols", c.stocks.symbols)
                text("custom_price_path", c.stocks.customPricePath)
                text("custom_change_path", c.stocks.customChangePath)
            }
            else -> Unit
        }
    }

    private companion object {
        /** The screens' provider ids (`WidgetKind.providers`) to the registry's factory ids; CalDAV is not built yet. */
        val PROVIDER_IDS = mapOf(
            "open-meteo" to "open_meteo", "openweathermap" to "openweather", "rss" to "rss",
            "json" to "json", "proxy" to "stocks_proxy", "ics" to "ics", "device" to "phone",
        )
    }
}

private fun AppConfig.dashboardMayUseEvenCloud(): Boolean = Feature.Dashboard.id in netSettings().evenCloudFeatures

private val WidgetKind.providerKind: ProviderKind<*>
    get() = when (this) {
        WidgetKind.Calendar -> CalendarProvider
        WidgetKind.Weather -> WeatherProvider
        WidgetKind.News -> NewsProvider
        WidgetKind.Stocks -> StocksProvider
    }

@Suppress("UNCHECKED_CAST") // The registry only returns factories of [kind], so the provider is a P of that kind.
private fun ProviderSet.Builder.addAny(kind: ProviderKind<*>, provider: Provider) {
    add(kind as ProviderKind<Provider>, provider)
}
