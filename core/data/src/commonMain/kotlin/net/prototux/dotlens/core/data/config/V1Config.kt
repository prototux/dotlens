package net.prototux.nothingeven.core.data.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// The parts of an evenapp v1 config.toml that P2 imports, with v1's types, defaults and legacy aliases
// (ported from evenapp v1 python/eveng2/config.py: dataclasses and _ALIASES). Everything else is ignored.

@Serializable
internal class V1Config(
    val glasses: V1Glasses = V1Glasses(),
    val ring: V1Ring = V1Ring(),
    val display: V1Display? = null,
    /** Legacy name of [display]. */
    val g2: V1Display? = null,
    val weather: V1Weather = V1Weather(),
    val news: NewsConfig = NewsConfig(),
    val stocks: V1Stocks = V1Stocks(),
    val calendar: CalendarConfig = CalendarConfig(),
    val dashboard: V1Dashboard = V1Dashboard(),
    val notifications: V1Notifications = V1Notifications(),
    val llm: V1Endpoint = V1Endpoint(),
    val stt: V1Endpoint = V1Endpoint(),
    val translate: V1Endpoint = V1Endpoint(),
    val lapin: V1Lapin = V1Lapin(),
    @SerialName("even_ai") val evenAi: V1EvenAi = V1EvenAi(),
)

/** v1 `EndpointCfg`. Empty defaults (v1's were localhost and its own model names): only what the file sets is imported. */
@Serializable
internal class V1Endpoint(
    @SerialName("base_url") val baseUrl: String = "",
    @SerialName("api_key") val apiKey: String = "",
    val model: String = "",
)

@Serializable
internal class V1Lapin(
    val url: String = "",
    val name: String = "Even G2",
    @SerialName("play_replies") val playReplies: Boolean = false,
    val tools: Boolean = true,
    @SerialName("identity_file") val identityFile: String = "",
)

/** `local` is v1's name for the pipeline backend. */
@Serializable
internal class V1EvenAi(
    val backend: String = "local",
    @SerialName("lapin_fallback") val lapinFallback: String = "local",
    @SerialName("save_history") val saveHistory: Boolean = true,
    @SerialName("hey_even") val heyEven: Boolean = true,
)

/** v1 `StocksCfg`: its provider defaulted to `yahoo`. */
@Serializable
internal class V1Stocks(
    val symbols: List<String> = emptyList(),
    val provider: String = "yahoo",
    @SerialName("custom_url") val customUrl: String = "",
    @SerialName("custom_price_path") val customPricePath: String = "price",
    @SerialName("custom_change_path") val customChangePath: String = "change_percent",
)

@Serializable
internal class V1Glasses(
    @SerialName("left_address") val leftAddress: String = "",
    @SerialName("right_address") val rightAddress: String = "",
)

@Serializable
internal class V1Ring(val address: String = "")

/** -1 means "leave unchanged" in v1. */
@Serializable
internal class V1Display(
    val brightness: Int = -1,
    @SerialName("auto_brightness") val autoBrightness: Boolean = false,
    @SerialName("head_up") val headUp: Boolean? = null,
    val headup: Boolean? = null,
    @SerialName("head_up_angle") val headUpAngle: Int = -1,
    @SerialName("headup_angle") val headupAngle: Int = -1,
    @SerialName("hud_height") val hudHeight: Int = -1,
    @SerialName("hud_depth") val hudDepth: Int = -1,
    @SerialName("apply_on_connect") val applyOnConnect: Boolean = true,
)

@Serializable
internal class V1Weather(
    @SerialName("base_url") val baseUrl: String = "https://api.openweathermap.org/data/2.5",
    @SerialName("api_key") val apiKey: String = "",
    val city: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val units: String = "metric",
    val lang: String = "en",
)

@Serializable
internal class V1Dashboard(
    @SerialName("refresh_s") val refreshS: Double = 300.0,
    @SerialName("calendar_refresh_s") val calendarRefreshS: Double = 600.0,
    @SerialName("clock_24h") val clock24h: Boolean = true,
    val celsius: Boolean = true,
    @SerialName("native_widgets") val nativeWidgets: List<String> = DashboardConfig.DEFAULT_WIDGETS,
    @SerialName("clear_on_connect") val clearOnConnect: Boolean = true,
)

@Serializable
internal class V1Notifications(
    val enabled: Boolean = false,
    @SerialName("auto_display") val autoDisplay: Boolean = true,
    @SerialName("display_seconds") val displaySeconds: Int = 5,
    @SerialName("do_not_disturb") val doNotDisturb: Boolean? = null,
    val dnd: Boolean? = null,
    /** `[[package, name], ...]`. */
    val apps: List<List<String>> = emptyList(),
    @SerialName("linux_dbus") val linuxDbus: Boolean = true,
)
