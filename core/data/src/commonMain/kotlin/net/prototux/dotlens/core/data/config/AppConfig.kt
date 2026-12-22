package net.prototux.dotlens.core.data.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.prototux.dotlens.core.data.config.conversate.ConversateConfig
import net.prototux.dotlens.core.data.firmware.FirmwareConfig

/**
 * The user's `config.toml` (decision D5): the v1 keys (evenapp v1 `python/eveng2/config.py`, same names and
 * defaults unless noted) plus `schema_version`, `[even_cloud]`, `[network]` and the app's own sections. Every
 * setting the screens show lives here (decision D25); [ConfigMigrations] upgrades older files.
 *
 * Secrets never live here: API keys go to the SecretStore ([SecretKeys]). A null value means "not set"
 * (v1 used -1 for "leave the glasses' setting unchanged"). Durations are whole seconds.
 *
 * Lists of `key=value` strings stand in for TOML tables with free-form keys (shortcuts, app names): ktoml
 * 0.7 does not encode maps.
 */
@Serializable
data class AppConfig(
    @SerialName("schema_version") val schemaVersion: Int = SCHEMA_VERSION,
    val ui: UiConfig = UiConfig(),
    val features: FeaturesConfig = FeaturesConfig(),
    val display: DisplayConfig = DisplayConfig(),
    val g1: G1Config = G1Config(),
    val input: InputConfig = InputConfig(),
    val llm: EndpointConfig = EndpointConfig(),
    val stt: EndpointConfig = EndpointConfig(),
    val tts: EndpointConfig = EndpointConfig(),
    val translate: EndpointConfig = EndpointConfig(),
    val search: SearchConfig = SearchConfig(),
    @SerialName("even_ai") val evenAi: EvenAiConfig = EvenAiConfig(),
    val lapin: LapinConfig = LapinConfig(),
    val navigation: NavigationConfig = NavigationConfig(),
    val weather: WeatherConfig = WeatherConfig(),
    val news: NewsConfig = NewsConfig(),
    val stocks: StocksConfig = StocksConfig(),
    val calendar: CalendarConfig = CalendarConfig(),
    val dashboard: DashboardConfig = DashboardConfig(),
    val notifications: NotificationsConfig = NotificationsConfig(),
    @SerialName("even_cloud") val evenCloud: EvenCloudConfig = EvenCloudConfig(),
    val network: NetworkConfig = NetworkConfig(),
    val providers: ProvidersConfig = ProvidersConfig(),
    val conversate: ConversateConfig = ConversateConfig(),
    val quicklist: QuickListConfig = QuickListConfig(),
    val notes: NotesConfig = NotesConfig(),
    // Translate, Transcribe, Teleprompt screens (AppsConfig.kt).
    val translation: TranslationConfig = TranslationConfig(),
    val transcribe: TranscribeConfig = TranscribeConfig(),
    val teleprompter: TeleprompterConfig = TeleprompterConfig(),
    val brief: BriefConfig = BriefConfig(),
    // Search, Terminal (ServersConfig.kt).
    val terminal: TerminalConfig = TerminalConfig(),
    // Firmware updates (core/data/firmware, P7).
    val firmware: FirmwareConfig = FirmwareConfig(),
) {
    companion object {
        /**
         * 2: `[ui]`, `[features]`, `[input]`, the provider sections, `[even_ai]`, `[lapin]` (P4).
         * 3: CalDAV accounts and Navigate's servers are providers (D44, [ProvidersMigration]).
         */
        const val SCHEMA_VERSION = 3
    }
}

/** The app's look; pure UI state. */
@Serializable
data class UiConfig(
    /** `nothing` (the default, P6), `material` or `even`. */
    val theme: String = "nothing",
    /** `system`, `light` or `dark`. */
    @SerialName("dark_mode") val darkMode: String = "system",
    /** Android 12+ wallpaper colours for the Material theme. */
    @SerialName("dynamic_color") val dynamicColor: Boolean = true,
    /** The first-run flow was finished or skipped; Settings' "Run setup again" clears it. */
    @SerialName("first_run_done") val firstRunDone: Boolean = false,
) {
    companion object {
        val THEMES = setOf("material", "nothing", "even")
        val DARK_MODES = setOf("system", "light", "dark")
    }
}

/**
 * Features the user turned off, by feature id (`even_ai`, `dashboard`, ...: the same ids as
 * [EvenCloudConfig.features] and the net policy). Listing the disabled ones keeps a new feature on by default.
 */
@Serializable
data class FeaturesConfig(val disabled: List<String> = emptyList())

/**
 * The glasses' shortcut matrix (decision I34: the input feature sends it on every connect). [shortcuts] holds
 * `<source>.<gesture>=<action>` entries in the input feature's names (`ring.long_press=even_ai`);
 * [dominantHand] is `left` or `right`. Null leaves the glasses' own value alone.
 */
@Serializable
data class InputConfig(
    @SerialName("dominant_hand") val dominantHand: String? = null,
    val shortcuts: List<String>? = null,
) {
    companion object {
        val HANDS = setOf("left", "right")
    }
}

/** An OpenAI-compatible server (v1 `EndpointCfg`: `base_url`, `model`); the key is the secret `<section>.api_key`. */
@Serializable
data class EndpointConfig(
    @SerialName("base_url") val baseUrl: String = "",
    val model: String = "",
)

/**
 * Who answers Even AI (PLAN §2.1 `AssistantBackend`): `pipeline` (STT -> LLM -> TTS on the user's servers),
 * `lapin` (a lapin assistant server, `[lapin]`) or `offline` (on-device models, P9). v1 called the
 * pipeline `local`. [lapinFallback] applies while the lapin server is unreachable: `pipeline` or `fail`.
 */
@Serializable
data class EvenAiConfig(
    val backend: String = "pipeline",
    @SerialName("lapin_fallback") val lapinFallback: String = "pipeline",
    /** Keep sessions in the local database for the glasses' history pages. */
    @SerialName("save_history") val saveHistory: Boolean = true,
    /** The firmware's "Hey Even" wake word (v1 `hey_even`, sent as 2.4.1 `EvenAIConfig`). */
    @SerialName("hey_even") val heyEven: Boolean = true,
    /** 2.4.1 `EvenAIConfig.autoExitTimeoutS`; 30 s is ours (unverified on hardware). */
    @SerialName("auto_exit_s") val autoExitS: Int = 30,
    /** The home screen's local suggestion sources; notifications off by default (their text shows on the glasses). */
    @SerialName("suggestion_sources") val suggestionSources: List<String> = DEFAULT_SOURCES,
    /** The web search offered to the model; empty: none. */
    @SerialName("search_engine_url") val searchEngineUrl: String = "",
    @SerialName("speak_replies") val speakReplies: Boolean = false,
    /** Empty: the built-in prompt. */
    @SerialName("system_prompt") val systemPrompt: String = "",
) {
    companion object {
        val BACKENDS = setOf("pipeline", "lapin", "offline")
        val FALLBACKS = setOf("pipeline", "fail")
        val SOURCES = setOf("calendar", "quick_list", "notes", "notifications", "recent_topics")
        val DEFAULT_SOURCES = listOf("calendar", "quick_list", "notes", "recent_topics")
    }
}

/**
 * What the Providers screen picks and fills (D25) beyond the keys the typed sections hold (`[llm] base_url`,
 * `[lapin] url`, ...). [selected]: `kind=id`, the implementation used for a kind. [values]: `kind.id.key=value`,
 * the value as JSON (`0.4`, `true`, `"fr"`, `["a","b"]`) so its type survives. Secrets are never here (SecretStore).
 *
 * An `id` is a factory id (`caldav`) or, for a kind with several configured instances, the factory id plus
 * `-<n>` (`caldav-2`, see `ProviderInstances` in :core:providers): CalDAV accounts (D44).
 * [secretMoves]: `from=to` secret-store keys a migration moved (schema 3) whose copy is still pending; the app
 * graph copies them ([SecretMoves]) and drops each entry once done. Key names only, never a value.
 */
@Serializable
data class ProvidersConfig(
    val selected: List<String> = emptyList(),
    val values: List<String> = emptyList(),
    @SerialName("secret_moves") val secretMoves: List<String> = emptyList(),
)

/** A lapin assistant server (v1 `LapinCfg`); the device token is the secret [SecretKeys.LAPIN_TOKEN]. */
@Serializable
data class LapinConfig(
    /** `ws://` or `wss://`, e.g. `wss://assistant.local:8765/v1/device`; empty: no lapin. */
    val url: String = "",
    /** The name the server shows on its Devices page. */
    val name: String = "Even G2",
    /** Play the assistant's own voice on this phone or computer. */
    @SerialName("play_replies") val playReplies: Boolean = false,
    /** Let the assistant run actions on the glasses (the `g2_` device tools). */
    val tools: Boolean = true,
)

/**
 * Navigate (v1 `NavigationCfg`: same names and defaults unless noted; decision D28). The servers (place search,
 * router, map tiles) are providers since schema 3 (D44): `[providers]` kinds `geocoder`, `router` and `map_tiles`.
 * [favorites] and [recent] are `name=destination` entries, the destination an address or `lat,lon` (v1 kept
 * favourites as pairs and recents in `nav_recent.json`). Ours: [app], [overviewMap], [miniMapRotation], [mapZoom],
 * [recent].
 */
@Serializable
data class NavigationConfig(
    /** `foot`, `bike` or `car` (v1 used the router's own names: `foot`, `driving`, `pedestrian`...). */
    val profile: String = "foot",
    /** Who routes and guides: `own` (the router provider), `osmand` or `comaps` (Android hand-off). */
    val app: String = "own",
    /** `auto` (phone GPS on Android, gpsd on the desktop), `phone`, `gpsd`, `fixed` or `simulate`. */
    @SerialName("location_source") val locationSource: String = "auto",
    @SerialName("gpsd_host") val gpsdHost: String = "127.0.0.1",
    @SerialName("gpsd_port") val gpsdPort: Int = 2947,
    @SerialName("fix_timeout_s") val fixTimeoutS: Int = 30,
    /** Start address used when no position is known. */
    @SerialName("origin_default") val originDefault: String = "",
    @SerialName("fixed_lat") val fixedLat: Double? = null,
    @SerialName("fixed_lon") val fixedLon: Double? = null,
    @SerialName("simulate_speed_mps") val simulateSpeedMps: Double = 1.4,
    /** `metric` or `imperial`. */
    val units: String = "metric",
    @SerialName("off_route_m") val offRouteM: Double = 45.0,
    /** Shifts the turn-icon table; 0 is the firmware numbering as v1 read it. */
    @SerialName("sign_offset") val signOffset: Int = 0,
    /** Clockwise roundabout and U-turn icons. */
    @SerialName("left_hand_traffic") val leftHandTraffic: Boolean = false,
    /** The glasses' travel-mode code (`navigateWorkMethod`, values unknown; 1 in the only capture). */
    @SerialName("method_code") val methodCode: Int = 1,
    val favorites: List<String> = emptyList(),
    val recent: List<String> = emptyList(),
    val minimap: Boolean = true,
    @SerialName("overview_map") val overviewMap: Boolean = true,
    /** `glasses` (send north-up, the glasses rotate it) or `phone` (drawn heading-up). */
    @SerialName("mini_map_rotation") val miniMapRotation: String = "glasses",
    @SerialName("map_zoom") val mapZoom: Int = 17,
    /** Schema 2's server keys, read only so the schema-3 migration can move them to `[providers]`; never written. */
    @SerialName("geocoder_url") val legacyGeocoderUrl: String? = null,
    @SerialName("router") val legacyRouter: String? = null,
    @SerialName("router_url") val legacyRouterUrl: String? = null,
    @SerialName("user_agent") val legacyUserAgent: String? = null,
    @SerialName("tile_url") val legacyTileUrl: String? = null,
    @SerialName("tile_attribution") val legacyTileAttribution: String? = null,
    @SerialName("osm_fallback") val legacyOsmFallback: Boolean? = null,
    @SerialName("osm_tiles_per_minute") val legacyOsmTilesPerMinute: Int? = null,
) {
    companion object {
        val PROFILES = setOf("foot", "bike", "car")
        val APPS = setOf("own", "osmand", "comaps")
        val LOCATION_SOURCES = setOf("auto", "phone", "gpsd", "fixed", "simulate")
        val UNITS = setOf("metric", "imperial")
        val ROTATIONS = setOf("glasses", "phone")
    }
}

/**
 * What only the G1 has. Null leaves the glasses' value; applied like [DisplayConfig], and with its `apply_on_connect`.
 * The dashboard's units are `[dashboard] celsius` and `clock_24h`.
 */
@Serializable
data class G1Config(
    /** Where the picture sits, 0 to 8, and how far away it seems, 1 to 9; sent only together. */
    val height: Int? = null,
    val depth: Int? = null,
    @SerialName("double_tap") val doubleTap: String? = null,
    /** Of the glasses' own texts, as a two-letter code. */
    val language: String? = null,
    @SerialName("dashboard_layout") val dashboardLayout: String = "dual",
    @SerialName("dashboard_pane") val dashboardPane: String = "notes",
    @SerialName("date_order") val dateOrder: String = "dmy",
) {
    companion object {
        const val MAP = "map"
        val DOUBLE_TAPS = setOf("none", "dashboard", "navigate", "translate", "teleprompt", "transcribe")
        val LAYOUTS = setOf("full", "dual", "minimal")
        val PANES = setOf("notes", "stocks", "news", "calendar", MAP)
        val DATE_ORDERS = setOf("mdy", "ymd", "dmy")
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
    /** New in schema 2. */
    @SerialName("wear_detection") val wearDetection: Boolean? = null,
    /** New in schema 2. */
    @SerialName("silent_mode") val silentMode: Boolean? = null,
)

/**
 * The weather widget's provider and location. [provider] is the screens' id (`open-meteo`, `openweathermap`,
 * `even`); an empty [baseUrl] uses the provider's own server (v1 defaulted to OpenWeatherMap's). The
 * OpenWeatherMap key is the secret [SecretKeys.WEATHER_API_KEY]. [city] doubles as the place name shown.
 */
@Serializable
data class WeatherConfig(
    @SerialName("base_url") val baseUrl: String = "",
    val city: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val units: String = "metric",
    val lang: String = "en",
    val provider: String = "open-meteo",
)

/** [provider]: `rss` or `even`. */
@Serializable
data class NewsConfig(
    val feeds: List<String> = listOf("https://feeds.bbci.co.uk/news/world/rss.xml"),
    @SerialName("max_items") val maxItems: Int = 12,
    val provider: String = "rss",
)

/**
 * [provider]: `custom` (the screens' "JSON endpoint", the default since schema 2), `proxy` (our stocks proxy,
 * [proxyUrl]), `even`, or v1's `yahoo` and `stooq` (kept from an imported v1 file; no provider implements them).
 */
@Serializable
data class StocksConfig(
    val symbols: List<String> = emptyList(),
    val provider: String = "custom",
    /** `custom` provider: a URL with `{symbol}` that returns JSON. */
    @SerialName("custom_url") val customUrl: String = "",
    @SerialName("custom_price_path") val customPricePath: String = "price",
    @SerialName("custom_change_path") val customChangePath: String = "change_percent",
    /** `proxy` provider: our stocks proxy (`server/stocks-proxy`, decision D33), e.g. `http://stocks.lan:8765`. */
    @SerialName("proxy_url") val proxyUrl: String = "",
)

@Serializable
data class CalendarConfig(
    /** ICS export links (CalDAV, Nextcloud). */
    @SerialName("ics_urls") val icsUrls: List<String> = emptyList(),
    @SerialName("days_ahead") val daysAhead: Int = 2,
    /** Android only: also read the phone's calendars. */
    @SerialName("android_calendar") val androidCalendar: Boolean = true,
    /** The screens' id: `ics`, `caldav` or `device`. */
    val provider: String = "ics",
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
    /** What the app feeds, in push order, by the dashboard feature's widget keys ([FEED_WIDGETS]). */
    val widgets: List<String> = DEFAULT_FEED_WIDGETS,
    /** Entries of [widgets] the user switched off; kept in [widgets] so their place is remembered. */
    @SerialName("disabled_widgets") val disabledWidgets: List<String> = emptyList(),
) {
    companion object {
        /** Widget names of v1 `docs/PROTOCOL_NATIVE.md` (dashboard widget order). */
        val WIDGETS: Set<String> = setOf("schedule", "news", "stock", "quicklist", "health")
        val DEFAULT_WIDGETS: List<String> = listOf("schedule", "news", "stock", "quicklist", "health")

        /** :core:features `dashboard.WidgetKind` keys. */
        val FEED_WIDGETS: Set<String> = setOf("calendar", "weather", "news", "stocks", "quicklist")
        val DEFAULT_FEED_WIDGETS: List<String> = listOf("calendar", "weather", "news", "stocks")
    }
}

/**
 * Phone/desktop notifications forwarded to the glasses. Off by default, as in v1 Python.
 * [allowedApps] holds app ids (Android package, desktop app name); only they are forwarded, so an empty list
 * forwards nothing. [forwardAll] (D57, off by default) forwards every app instead, the list kept for later.
 * v1's `apps` held `[id, name]` pairs; the name comes from the OS, or from [appNames] (`id=name`) for apps
 * the user added by hand or switched off (an app in [appNames] but not in [allowedApps] is listed, off).
 */
@Serializable
data class NotificationsConfig(
    val enabled: Boolean = false,
    @SerialName("auto_display") val autoDisplay: Boolean = true,
    @SerialName("display_seconds") val displaySeconds: Int = 5,
    @SerialName("do_not_disturb") val doNotDisturb: Boolean = false,
    @SerialName("allowed_apps") val allowedApps: List<String> = emptyList(),
    /** D57: forward every app's notifications, not only [allowedApps]. */
    @SerialName("forward_all") val forwardAll: Boolean = false,
    /** Desktop: read notifications from the D-Bus session bus. */
    @SerialName("linux_dbus") val linuxDbus: Boolean = true,
    @SerialName("app_names") val appNames: List<String> = emptyList(),
)

/**
 * Even Realities' cloud (PLAN §2.4, D8): reachable only when [enabled] and the calling feature's id is in
 * [features]. Both are off by default; :core:net enforces them. The ids are the features' own
 * (`dashboard`, `even_ai`, `firmware`, ...): every HTTP client a feature's providers open is attributed to
 * that feature, so the policy and this list use the same names. [features] is kept while [enabled] is off.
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
