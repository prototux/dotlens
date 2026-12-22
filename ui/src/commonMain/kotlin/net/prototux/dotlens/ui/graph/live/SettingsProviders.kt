package net.prototux.dotlens.ui.graph.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.core.providers.Provider
import net.prototux.dotlens.core.providers.ProviderKind
import net.prototux.dotlens.core.providers.Providers
import net.prototux.dotlens.core.providers.calendar.CalendarProvider
import net.prototux.dotlens.core.providers.news.NewsProvider
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.stocks.StocksProvider
import net.prototux.dotlens.core.providers.weather.WeatherProvider
import net.prototux.dotlens.ui.model.Feature
import net.prototux.dotlens.ui.model.ProviderRef
import net.prototux.dotlens.ui.model.WidgetKind

/**
 * The dashboard's providers as config.toml picks them, built for every use like Even AI's ([AssistantProviders]), so an
 * edit, a new API key or another CalDAV login applies to the next refresh. Their clients are opened on behalf of the
 * dashboard feature, so its Even-cloud toggle applies. A provider whose settings are incomplete (Open-Meteo without a
 * location) is left out and logged once; the dashboard then shows that widget as unavailable.
 */
class SettingsProviders(
    private val config: StateFlow<AppConfig>,
    private val builder: ProviderBuilder,
    private val log: (String) -> Unit = {},
) : Providers {
    /** What was last logged per widget: the dashboard asks again at every refresh. */
    private val problems = MutableStateFlow<Map<WidgetKind, String>>(emptyMap())

    @Suppress("UNCHECKED_CAST") // The builder only returns providers of the kind the ref names.
    override suspend fun <P : Provider> all(kind: ProviderKind<P>): List<P> {
        val widget = WidgetKind.entries.firstOrNull { it.providerKind == kind } ?: return emptyList()
        return listOfNotNull(build(widget, config.value) as P?)
    }

    private suspend fun build(kind: WidgetKind, c: AppConfig): Provider? {
        val widget = c.toSettings().dashboard.widget(kind).takeIf { it.enabled } ?: return null
        val evenCloud = c.dashboardMayUseEvenCloud()
        val ref = PROVIDER_IDS[widget.provider]?.let { ProviderRef(kind.providerKindName, it) }
        if (ref == null || builder.factory(ref, evenCloud) == null) {
            return null.also { problem(kind, "provider '${widget.provider}' is not available in this build") }
        }
        val saved = c.savedProviders()
        // What the Providers screen holds wins over the section's value, which is what the Dashboard screen edits.
        val values = rawSettings(ref.id, c) + saved.values(ref)
        return when (val b = builder.build(ref, values, Feature.Dashboard.id, evenCloud, saved = saved)) {
            is ProviderBuild.Ok -> b.provider.also { problems.update { it - kind } }
            is ProviderBuild.Missing -> null.also { problem(kind, b.why) }
        }
    }

    private fun problem(kind: WidgetKind, why: String) {
        if (problems.getAndUpdate { it + (kind to why) }[kind] != why) log("dashboard: ${kind.label}: $why")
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
        /** The screens' provider ids (`WidgetKind.providers`) to the registry's factory ids. */
        val PROVIDER_IDS = mapOf(
            "open-meteo" to "open_meteo", "openweathermap" to "openweather", "rss" to "rss",
            "json" to "json", "proxy" to "stocks_proxy", "ics" to "ics", "caldav" to "caldav", "device" to "phone",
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
