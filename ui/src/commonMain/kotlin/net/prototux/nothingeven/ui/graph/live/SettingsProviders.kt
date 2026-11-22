package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.StateFlow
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
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.EndpointKind
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.WidgetKind
import kotlin.concurrent.Volatile

/**
 * The dashboard's providers as the screens pick them (decision I24), rebuilt when the picks or endpoints
 * change. A provider whose settings the screens cannot supply yet (Open-Meteo needs a location) is left out
 * and logged once per rebuild; the dashboard then shows that widget as unavailable.
 */
class SettingsProviders(
    private val settings: StateFlow<AppSettings>,
    private val registry: ProviderRegistry,
    private val http: HttpFactory,
    private val log: (String) -> Unit = {},
) : Providers {
    private class Built(val key: Any, val set: ProviderSet)

    @Volatile
    private var built: Built? = null

    override fun <P : Provider> all(kind: ProviderKind<P>): List<P> = current().all(kind)

    private fun current(): ProviderSet {
        val s = settings.value
        val key = Triple(s.dashboard, s.endpoints, s.evenCloud)
        built?.takeIf { it.key == key }?.let { return it.set }
        return build(s).also { built = Built(key, it) }
    }

    private fun build(s: AppSettings): ProviderSet {
        val out = ProviderSet.Builder()
        for (widget in s.dashboard.widgets.filter { it.enabled }) {
            val kind = widget.kind.providerKind
            val id = PROVIDER_IDS[widget.provider]
            val factory = id?.let { registry.find(kind, it, s.mayUseEvenCloud(Feature.Dashboard)) }
            if (factory == null) {
                log("dashboard: ${widget.kind.label} provider '${widget.provider}' is not available in this build")
                continue
            }
            when (val r = factory.build(rawSettings(factory.id, s), http)) {
                is BuildResult.Built -> out.addAny(kind, r.provider)
                is BuildResult.Invalid ->
                    log("dashboard: ${widget.kind.label} provider '${factory.id}' needs ${r.errors.joinToString { it.key }}")
            }
        }
        return out.build()
    }

    /** What the screens hold for a provider: the endpoint URL of its kind. */
    private fun rawSettings(factoryId: String, s: AppSettings): Map<String, SettingValue> {
        fun url(kind: EndpointKind) = s.endpoint(kind).url.trim().takeIf { it.isNotEmpty() }
        return when (factoryId) {
            "open_meteo" -> listOfNotNull(url(EndpointKind.Weather)?.let { "base_url" to SettingValue.Text(it) }).toMap()
            "rss" -> listOfNotNull(url(EndpointKind.News)?.let { "feeds" to SettingValue.TextList(listOf(it)) }).toMap()
            "ics" -> listOfNotNull(url(EndpointKind.Calendar)?.let { "ics_urls" to SettingValue.TextList(listOf(it)) }).toMap()
            "json" -> listOfNotNull(url(EndpointKind.Stocks)?.let { "custom_url" to SettingValue.Text(it) }).toMap()
            else -> emptyMap()
        }
    }

    private companion object {
        /** The screens' provider ids (`WidgetKind.providers`) to the registry's factory ids; CalDAV is not built yet. */
        val PROVIDER_IDS = mapOf(
            "open-meteo" to "open_meteo", "openweathermap" to "openweather", "rss" to "rss",
            "json" to "json", "ics" to "ics", "device" to "phone",
        )
    }
}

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
