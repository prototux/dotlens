package net.prototux.nothingeven.core.data.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The user's `config.toml` (decision D5): the v1 keys (evenapp v1 `python/eveng2/config.py`, same names and
 * defaults unless noted) plus `schema_version`, `[even_cloud]` and `[network]`.
 *
 * Secrets never live here: API keys go to the SecretStore ([SecretKeys]). A null value means "not set"
 * (v1 used -1 for "leave the glasses' setting unchanged"). Durations are whole seconds.
 */
@Serializable
data class AppConfig(
    @SerialName("schema_version") val schemaVersion: Int = SCHEMA_VERSION,
    val display: DisplayConfig = DisplayConfig(),
    val weather: WeatherConfig = WeatherConfig(),
    val news: NewsConfig = NewsConfig(),
    val stocks: StocksConfig = StocksConfig(),
    val calendar: CalendarConfig = CalendarConfig(),
    val dashboard: DashboardConfig = DashboardConfig(),
    val notifications: NotificationsConfig = NotificationsConfig(),
    @SerialName("even_cloud") val evenCloud: EvenCloudConfig = EvenCloudConfig(),
    val network: NetworkConfig = NetworkConfig(),
) {
    companion object {
        const val SCHEMA_VERSION = 1
    }
}

/** Applied to the glasses at every connection when [applyOnConnect]; null leaves the glasses' value. */
@Serializable
data class DisplayConfig(
    val brightness: Int? = null,
    @SerialName("auto_brightness") val autoBrightness: Boolean = false,
    @SerialName("head_up") val headUp: Boolean? = null,
    @SerialName("head_up_angle") val headUpAngle: Int? = null,
    @SerialName("hud_height") val hudHeight: Int? = null,
    @SerialName("hud_depth") val hudDepth: Int? = null,
    @SerialName("apply_on_connect") val applyOnConnect: Boolean = true,
)

/** OpenWeather(-compatible) API; the key is the secret [SecretKeys.WEATHER_API_KEY]. */
@Serializable
data class WeatherConfig(
    @SerialName("base_url") val baseUrl: String = "https://api.openweathermap.org/data/2.5",
    val city: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val units: String = "metric",
    val lang: String = "en",
)

@Serializable
data class NewsConfig(
    val feeds: List<String> = listOf("https://feeds.bbci.co.uk/news/world/rss.xml"),
    @SerialName("max_items") val maxItems: Int = 12,
)

@Serializable
data class StocksConfig(
    val symbols: List<String> = emptyList(),
    val provider: String = "yahoo",
    /** `custom` provider: a URL with `{symbol}` that returns JSON. */
    @SerialName("custom_url") val customUrl: String = "",
    @SerialName("custom_price_path") val customPricePath: String = "price",
    @SerialName("custom_change_path") val customChangePath: String = "change_percent",
)

@Serializable
data class CalendarConfig(
    /** ICS export links (CalDAV, Nextcloud). */
    @SerialName("ics_urls") val icsUrls: List<String> = emptyList(),
    @SerialName("days_ahead") val daysAhead: Int = 2,
    /** Android only: also read the phone's calendars. */
    @SerialName("android_calendar") val androidCalendar: Boolean = true,
)

/** The glasses' own head-up dashboard. v1's `native` and `pages` (EvenHub pages) are gone: it is always native. */
@Serializable
data class DashboardConfig(
    @SerialName("refresh_s") val refreshS: Int = 300,
    @SerialName("calendar_refresh_s") val calendarRefreshS: Int = 600,
    @SerialName("clock_24h") val clock24h: Boolean = true,
    val celsius: Boolean = true,
    @SerialName("native_widgets") val nativeWidgets: List<String> = DEFAULT_WIDGETS,
    /** Wipe widget data left by the official app before pushing ours. */
    @SerialName("clear_on_connect") val clearOnConnect: Boolean = true,
) {
    companion object {
        /** Widget names of v1 `docs/PROTOCOL_NATIVE.md` (dashboard widget order). */
        val WIDGETS: Set<String> = setOf("schedule", "news", "stock", "quicklist", "health")
        val DEFAULT_WIDGETS: List<String> = listOf("schedule", "news", "stock", "quicklist", "health")
    }
}

/**
 * Phone/desktop notifications forwarded to the glasses. Off by default, as in v1 Python.
 * [allowedApps] holds app ids (Android package, desktop app name); empty forwards every app.
 * v1's `apps` held `[id, name]` pairs; the name now comes from the OS.
 */
@Serializable
data class NotificationsConfig(
    val enabled: Boolean = false,
    @SerialName("auto_display") val autoDisplay: Boolean = true,
    @SerialName("display_seconds") val displaySeconds: Int = 5,
    @SerialName("do_not_disturb") val doNotDisturb: Boolean = false,
    @SerialName("allowed_apps") val allowedApps: List<String> = emptyList(),
    /** Desktop: read notifications from the D-Bus session bus. */
    @SerialName("linux_dbus") val linuxDbus: Boolean = true,
)

/**
 * Even Realities' cloud (PLAN §2.4, D8): reachable only when [enabled] and the calling feature's id is in
 * [features]. Both are off by default; :core:net enforces them.
 */
@Serializable
data class EvenCloudConfig(
    val enabled: Boolean = false,
    val features: List<String> = emptyList(),
)

@Serializable
data class NetworkConfig(
    /** Hosts that may be reached without TLS (decision D9: user-listed hosts only). */
    @SerialName("cleartext_hosts") val cleartextHosts: List<String> = emptyList(),
    /** No egress except loopback. */
    val offline: Boolean = false,
)
