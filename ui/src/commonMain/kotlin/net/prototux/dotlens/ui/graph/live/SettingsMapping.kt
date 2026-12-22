package net.prototux.dotlens.ui.graph.live

import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.core.data.config.EndpointConfig
import net.prototux.dotlens.core.device.NotificationApp
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.ui.model.AppSettings
import net.prototux.dotlens.ui.model.DarkMode
import net.prototux.dotlens.ui.model.DashboardSettings
import net.prototux.dotlens.ui.model.Endpoint
import net.prototux.dotlens.ui.model.EndpointKind
import net.prototux.dotlens.ui.model.Feature
import net.prototux.dotlens.ui.model.FeatureSettings
import net.prototux.dotlens.ui.model.NetworkSettings
import net.prototux.dotlens.ui.model.NotificationSettings
import net.prototux.dotlens.ui.model.ThemeId
import net.prototux.dotlens.ui.model.WeatherLocation
import net.prototux.dotlens.ui.model.WidgetKind
import net.prototux.dotlens.ui.model.WidgetSettings

// The screens' AppSettings <-> config.toml (decision D25: the config is the one persisted source). withSettings
// writes only what AppSettings holds, so every other key (display, input, Even AI prompts, ...) is kept.

/** What the screens show of [this] config. */
fun AppConfig.toSettings(): AppSettings = AppSettings(
    theme = ThemeId.entries.firstOrNull { it.configName() == ui.theme } ?: ThemeId.Nothing,
    darkMode = DarkMode.entries.firstOrNull { it.configName() == ui.darkMode } ?: DarkMode.System,
    dynamicColor = ui.dynamicColor,
    firstRunDone = ui.firstRunDone,
    evenCloud = evenCloud.enabled,
    features = Feature.entries.associateWith { f ->
        FeatureSettings(enabled = if (f == Feature.Brief) brief.enabled else f.id.value !in features.disabled, evenCloud = f.id.value in evenCloud.features)
    },
    endpoints = EndpointKind.entries.mapNotNull { kind ->
        endpoint(kind).takeIf { it.url.isNotEmpty() || it.model.isNotEmpty() }?.let { kind to it }
    }.toMap(),
    dashboard = dashboardSettings(),
    notifications = NotificationSettings(enabled = notifications.enabled, apps = notificationApps(), forwardAll = notifications.forwardAll),
    evenAi = evenAiSettings(),
    providers = providerSettings(),
    apps = appsSettings(),
    network = NetworkSettings(cleartextHosts = network.cleartextHosts),
).normalized()

/** [this] config with what [s] holds written over it. */
fun AppConfig.withSettings(s: AppSettings): AppConfig {
    val evenCloudIds = Feature.entries.filter { s.feature(it).evenCloud }.map { it.id.value }
    val knownIds = Feature.entries.map { it.id.value }.toSet()
    return copy(
        ui = ui.copy(
            theme = s.theme.configName(),
            darkMode = s.darkMode.configName(),
            dynamicColor = s.dynamicColor,
            firstRunDone = s.firstRunDone,
        ),
        features = features.copy(
            // Ids of features this build does not know stay as they are.
            disabled = features.disabled.filter { it !in knownIds } + Feature.entries.filter { it != Feature.Brief && !s.feature(it).enabled }.map { it.id.value },
        ),
        // Off by default, so its switch is its own section's and not one more "disabled" id.
        brief = brief.copy(enabled = s.feature(Feature.Brief).enabled),
        evenCloud = evenCloud.copy(enabled = s.evenCloud, features = evenCloud.features.filter { it !in knownIds } + evenCloudIds),
        network = network.copy(cleartextHosts = s.network.cleartextHosts),
    ).withProviders(s.providers).withEndpoints(s, was = this).withDashboard(s.dashboard).withLook(s.dashboard.look).withNotifications(s.notifications).withEvenAi(s.evenAi)
        .withApps(s.apps, was = this)
}

private fun AppConfig.endpoint(kind: EndpointKind): Endpoint = when (kind) {
    EndpointKind.Llm -> llm.toEndpoint(kind)
    EndpointKind.Stt -> stt.toEndpoint(kind)
    EndpointKind.Tts -> tts.toEndpoint(kind)
    EndpointKind.Translate -> translate.toEndpoint(kind)
    EndpointKind.Search -> Endpoint(kind, search.baseUrl)
    EndpointKind.Lapin -> Endpoint(kind, lapin.url)
    EndpointKind.Weather -> Endpoint(kind, weather.baseUrl)
    EndpointKind.News -> Endpoint(kind, news.feeds.firstOrNull().orEmpty())
    EndpointKind.Calendar -> Endpoint(kind, calendar.icsUrls.firstOrNull().orEmpty())
    EndpointKind.Stocks -> Endpoint(kind, stocks.customUrl)
    // The place search is the geocoder provider since schema 3 (D44).
    EndpointKind.Maps -> Endpoint(kind, (providerValue(GEOCODER_REF, "base_url") as? SettingValue.Text)?.value.orEmpty())
}

private fun EndpointConfig.toEndpoint(kind: EndpointKind) = Endpoint(kind, baseUrl, model)

/**
 * The screens show one URL per kind; for the list-backed ones (feeds, ICS links) it is the first, the rest stay.
 * The Providers screen edits some of the same keys: an endpoint value replaces the config's only when it differs
 * from what the config held before this save ([was]), so an edit on either screen wins over the other's copy.
 */
private fun AppConfig.withEndpoints(s: AppSettings, was: AppConfig): AppConfig {
    fun url(kind: EndpointKind) = s.endpoint(kind).url.trim()
    fun changed(kind: EndpointKind, now: String, before: String) = url(kind).takeIf { it != before } ?: now
    fun server(kind: EndpointKind, now: EndpointConfig, before: EndpointConfig): EndpointConfig {
        val e = s.endpoint(kind)
        return EndpointConfig(
            baseUrl = e.url.trim().takeIf { it != before.baseUrl } ?: now.baseUrl,
            model = e.model.trim().takeIf { it != before.model } ?: now.model,
        )
    }
    val maps = url(EndpointKind.Maps)
    val geocoder = if (maps == was.endpoint(EndpointKind.Maps).url) this else withProviderValue(GEOCODER_REF, "base_url", SettingValue.Text(maps))
    return geocoder.copy(
        llm = server(EndpointKind.Llm, llm, was.llm),
        stt = server(EndpointKind.Stt, stt, was.stt),
        tts = server(EndpointKind.Tts, tts, was.tts),
        translate = server(EndpointKind.Translate, translate, was.translate),
        // The Endpoints card's search URL is SearXNG's (`[search] base_url`); OpenSERP has its own key.
        search = search.copy(baseUrl = changed(EndpointKind.Search, search.baseUrl, was.search.baseUrl)),
        lapin = lapin.copy(url = changed(EndpointKind.Lapin, lapin.url, was.lapin.url)),
        weather = weather.copy(baseUrl = url(EndpointKind.Weather)),
        news = news.copy(feeds = news.feeds.withFirst(url(EndpointKind.News))),
        calendar = calendar.copy(icsUrls = calendar.icsUrls.withFirst(url(EndpointKind.Calendar))),
        stocks = stocks.copy(customUrl = url(EndpointKind.Stocks)),
    )
}

private fun List<String>.withFirst(url: String): List<String> = when {
    url.isEmpty() -> drop(1)
    firstOrNull() == url -> this
    else -> listOf(url) + drop(1)
}

private fun AppConfig.dashboardSettings(): DashboardSettings {
    val byKey = WidgetKind.entries.associateBy { it.featureKey }
    // Kinds the config does not feed are listed last, off, so the screens can still offer them.
    val ordered = dashboard.widgets.mapNotNull { byKey[it] } + WidgetKind.entries.filter { it.featureKey !in dashboard.widgets }
    return DashboardSettings(
        widgets = ordered.map { kind ->
            val fed = kind.featureKey in dashboard.widgets && kind.featureKey !in dashboard.disabledWidgets
            WidgetSettings(kind, enabled = fed, provider = providerOf(kind))
        },
        refreshMinutes = (dashboard.refreshS / 60).coerceAtLeast(1),
        weather = if (weather.lat != null && weather.lon != null) WeatherLocation(weather.lat!!, weather.lon!!, weather.city) else null,
        stockSymbols = stocks.symbols,
        look = look(),
    )
}

private fun AppConfig.withDashboard(d: DashboardSettings): AppConfig {
    val uiKeys = d.widgets.map { it.kind.featureKey }
    // Widgets the screens do not show (quicklist) keep their place relative to the end and their switch.
    val others = dashboard.widgets.filter { key -> WidgetKind.entries.none { it.featureKey == key } }
    fun provider(kind: WidgetKind) = d.widget(kind).provider
    return copy(
        dashboard = dashboard.copy(
            widgets = uiKeys + others,
            disabledWidgets = d.widgets.filter { !it.enabled }.map { it.kind.featureKey } + dashboard.disabledWidgets.filter { it in others },
            refreshS = d.refreshMinutes * 60,
        ),
        weather = weather.copy(
            provider = provider(WidgetKind.Weather),
            lat = d.weather?.latitude,
            lon = d.weather?.longitude,
            // A place typed without coordinates (v1's `city`) is kept until a location replaces it.
            city = d.weather?.name ?: if (weather.lat == null) weather.city else "",
        ),
        news = news.copy(provider = provider(WidgetKind.News)),
        calendar = calendar.copy(provider = provider(WidgetKind.Calendar)),
        stocks = stocks.copy(provider = provider(WidgetKind.Stocks).let { if (it == JSON_STOCKS) CUSTOM_STOCKS else it }, symbols = d.stockSymbols),
    )
}

private fun AppConfig.providerOf(kind: WidgetKind): String = when (kind) {
    WidgetKind.Calendar -> calendar.provider
    WidgetKind.Weather -> weather.provider
    WidgetKind.News -> news.provider
    WidgetKind.Stocks -> stocks.provider.let { if (it == CUSTOM_STOCKS) JSON_STOCKS else it }
}

/** Configured apps: allowed ones on, the others named in `app_names` off. Names default to the id. */
private fun AppConfig.notificationApps(): List<NotificationApp> {
    val names = notifications.appNames.associate { it.substringBefore('=') to it.substringAfter('=') }
    val allowed = notifications.allowedApps.map { NotificationApp(it, names[it] ?: it, enabled = true) }
    val off = names.filterKeys { it !in notifications.allowedApps }.map { (id, name) -> NotificationApp(id, name, enabled = false) }
    return allowed + off
}

private fun AppConfig.withNotifications(n: NotificationSettings): AppConfig = copy(
    notifications = notifications.copy(
        enabled = n.enabled,
        forwardAll = n.forwardAll,
        allowedApps = n.apps.filter { it.enabled }.map { it.appId },
        appNames = n.apps.map { "${it.appId}=${it.name}" },
    ),
)

/** The screens' "JSON endpoint" is the config's (v1) `custom` stocks provider. */
private const val JSON_STOCKS = "json"
private const val CUSTOM_STOCKS = "custom"

/** `EvenAi` -> `even_ai`: enum names as config values (the same rule as :core:features). */
internal fun Enum<*>.configName(): String =
    name.flatMapIndexed { i, c -> if (c.isUpperCase() && i > 0) listOf('_', c.lowercaseChar()) else listOf(c.lowercaseChar()) }
        .joinToString("")
