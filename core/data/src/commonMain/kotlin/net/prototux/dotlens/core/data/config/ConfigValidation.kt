package net.prototux.dotlens.core.data.config

/**
 * Every problem in this config as `section.key: message`; empty when valid. Display ranges are v1's
 * (`android/.../config/Schema.kt` help texts), unverified on hardware for firmware 2.4.1.
 */
fun AppConfig.problems(): List<String> = buildList {
    fun rule(ok: Boolean, key: String, message: () -> String) {
        if (!ok) add("$key: ${message()}")
    }
    fun inRange(value: Int?, range: IntRange, key: String) =
        rule(value == null || value in range, key) { "$value is outside $range" }
    fun urls(values: List<String>, key: String) = values.forEach { url ->
        rule(url.startsWith("https://") || url.startsWith("http://"), key) { "'$url' is not an http(s) URL" }
    }
    fun optionalUrl(url: String, key: String) = urls(listOfNotNull(url.takeIf { it.isNotEmpty() }), key)
    fun oneOf(value: String, allowed: Set<String>, key: String) =
        rule(value in allowed, key) { "'$value' is not one of $allowed" }
    fun pairs(values: List<String>, key: String, shape: Regex) = values.forEach { entry ->
        rule(shape.matches(entry), key) { "'$entry' is not ${shape.pattern}" }
    }

    rule(schemaVersion == AppConfig.SCHEMA_VERSION, "schema_version") { "$schemaVersion, expected ${AppConfig.SCHEMA_VERSION}" }

    oneOf(ui.theme, UiConfig.THEMES, "ui.theme")
    oneOf(ui.darkMode, UiConfig.DARK_MODES, "ui.dark_mode")
    rule(features.disabled.none { it.isBlank() }, "features.disabled") { "blank feature id" }

    inRange(display.brightness, 0..100, "display.brightness")
    inRange(display.headUpAngle, 0..60, "display.head_up_angle")
    inRange(display.hudHeight, 0..12, "display.hud_height")
    inRange(display.hudDepth, 0..2, "display.hud_depth")

    inRange(g1.height, 0..8, "g1.height")
    inRange(g1.depth, 1..9, "g1.depth")
    g1.doubleTap?.let { oneOf(it, G1Config.DOUBLE_TAPS, "g1.double_tap") }
    oneOf(g1.dashboardLayout, G1Config.LAYOUTS, "g1.dashboard_layout")
    oneOf(g1.dashboardPane, G1Config.PANES, "g1.dashboard_pane")
    oneOf(g1.dateOrder, G1Config.DATE_ORDERS, "g1.date_order")

    rule(input.dominantHand == null || input.dominantHand in InputConfig.HANDS, "input.dominant_hand") {
        "'${input.dominantHand}' is not one of ${InputConfig.HANDS}"
    }
    pairs(input.shortcuts.orEmpty(), "input.shortcuts", SHORTCUT_ENTRY)

    optionalUrl(llm.baseUrl, "llm.base_url")
    optionalUrl(stt.baseUrl, "stt.base_url")
    optionalUrl(tts.baseUrl, "tts.base_url")
    optionalUrl(translate.baseUrl, "translate.base_url")
    optionalUrl(search.baseUrl, "search.base_url")
    navigationProblems(navigation).forEach { add(it) }
    oneOf(quicklist.backend, QuickListConfig.BACKENDS, "quicklist.backend")
    oneOf(quicklist.androidProvider, QuickListConfig.ANDROID_PROVIDERS, "quicklist.android_provider")
    optionalUrl(quicklist.caldavUrl, "quicklist.caldav_url")
    rule(quicklist.caldavAccount.isEmpty() || PROVIDER_ID.matches(quicklist.caldavAccount), "quicklist.caldav_account") {
        "'${quicklist.caldavAccount}' is not a provider id"
    }
    rule(quicklist.pollS >= 30, "quicklist.poll_s") { "must be at least 30" }
    oneOf(notes.backend, NotesConfig.BACKENDS, "notes.backend")
    optionalUrl(notes.caldavUrl, "notes.caldav_url")
    rule(notes.caldavAccount.isEmpty() || PROVIDER_ID.matches(notes.caldavAccount), "notes.caldav_account") {
        "'${notes.caldavAccount}' is not a provider id"
    }
    oneOf(evenAi.backend, EvenAiConfig.BACKENDS, "even_ai.backend")
    oneOf(evenAi.lapinFallback, EvenAiConfig.FALLBACKS, "even_ai.lapin_fallback")
    inRange(evenAi.autoExitS, 5..600, "even_ai.auto_exit_s")
    evenAi.suggestionSources.forEach { oneOf(it, EvenAiConfig.SOURCES, "even_ai.suggestion_sources") }
    optionalUrl(evenAi.searchEngineUrl, "even_ai.search_engine_url")
    pairs(providers.selected, "providers.selected", PROVIDER_SELECTED)
    pairs(providers.values, "providers.values", PROVIDER_VALUE)
    pairs(providers.secretMoves, "providers.secret_moves", SECRET_MOVE)
    rule(lapin.url.isEmpty() || lapin.url.startsWith("ws://") || lapin.url.startsWith("wss://"), "lapin.url") {
        "'${lapin.url}' is not a ws(s) URL"
    }

    optionalUrl(weather.baseUrl, "weather.base_url")
    oneOf(weather.provider, WEATHER_PROVIDERS, "weather.provider")
    rule(weather.units in WEATHER_UNITS, "weather.units") { "'${weather.units}' is not one of $WEATHER_UNITS" }
    rule(weather.lat == null || weather.lat in -90.0..90.0, "weather.lat") { "${weather.lat} is not a latitude" }
    rule(weather.lon == null || weather.lon in -180.0..180.0, "weather.lon") { "${weather.lon} is not a longitude" }

    urls(news.feeds, "news.feeds")
    rule(news.maxItems >= 1, "news.max_items") { "must be at least 1" }
    oneOf(news.provider, NEWS_PROVIDERS, "news.provider")

    rule(stocks.provider in STOCK_PROVIDERS, "stocks.provider") { "'${stocks.provider}' is not one of $STOCK_PROVIDERS" }
    // An empty URL is "not set up yet"; the dashboard then reports the widget as unavailable.
    if (stocks.provider == "custom" && stocks.customUrl.isNotEmpty()) {
        rule("{symbol}" in stocks.customUrl, "stocks.custom_url") { "the custom provider needs a URL with {symbol}" }
    }

    urls(calendar.icsUrls, "calendar.ics_urls")
    rule(calendar.daysAhead >= 0, "calendar.days_ahead") { "must not be negative" }
    oneOf(calendar.provider, CALENDAR_PROVIDERS, "calendar.provider")

    rule(dashboard.refreshS > 0, "dashboard.refresh_s") { "must be positive" }
    rule(dashboard.calendarRefreshS > 0, "dashboard.calendar_refresh_s") { "must be positive" }
    val unknownWidgets = dashboard.nativeWidgets - DashboardConfig.WIDGETS
    rule(unknownWidgets.isEmpty(), "dashboard.native_widgets") { "unknown $unknownWidgets, known ${DashboardConfig.WIDGETS}" }
    rule(dashboard.nativeWidgets.size == dashboard.nativeWidgets.toSet().size, "dashboard.native_widgets") { "duplicates" }
    val unknownFeeds = dashboard.widgets - DashboardConfig.FEED_WIDGETS
    rule(unknownFeeds.isEmpty(), "dashboard.widgets") { "unknown $unknownFeeds, known ${DashboardConfig.FEED_WIDGETS}" }
    rule(dashboard.widgets.size == dashboard.widgets.toSet().size, "dashboard.widgets") { "duplicates" }
    val strayOff = dashboard.disabledWidgets - dashboard.widgets.toSet()
    rule(strayOff.isEmpty(), "dashboard.disabled_widgets") { "$strayOff are not in dashboard.widgets" }

    rule(notifications.displaySeconds >= 1, "notifications.display_seconds") { "must be at least 1" }
    rule(notifications.allowedApps.none { it.isBlank() }, "notifications.allowed_apps") { "blank app id" }
    pairs(notifications.appNames, "notifications.app_names", APP_NAME_ENTRY)

    rule(evenCloud.features.none { it.isBlank() }, "even_cloud.features") { "blank feature id" }
    val badHosts = network.cleartextHosts.filterNot(::isCleartextHost)
    rule(badHosts.isEmpty(), "network.cleartext_hosts") { "$badHosts: host names only, no scheme, port or path" }

    addAll(conversate.problems())
    addAll(serverProblems(this@problems))
}

private val WEATHER_UNITS = setOf("metric", "imperial", "standard")
private val STOCK_PROVIDERS = setOf("yahoo", "stooq", "custom", "even", "proxy")
private val WEATHER_PROVIDERS = setOf("open-meteo", "openweathermap", "even")
private val NEWS_PROVIDERS = setOf("rss", "even")
private val CALENDAR_PROVIDERS = setOf("ics", "caldav", "device")
private val SHORTCUT_ENTRY = Regex("""[a-z_]+\.[a-z_]+=[a-z_]+""")
private val PROVIDER_SELECTED = Regex("""[a-z_]+=[a-z0-9_-]+""")
private val PROVIDER_VALUE = Regex("""[a-z_]+\.[a-z0-9_-]+\.[a-z0-9_]+=.+""")
private val PROVIDER_ID = Regex("""[a-z0-9_-]+""")
private val SECRET_MOVE = Regex("""[a-z0-9_.-]+=[a-z0-9_.-]+""")
private val APP_NAME_ENTRY = Regex("""[^=\s][^=]*=.*""")
/** A valid `[network] cleartext_hosts` entry: a host name, an IPv4 or an IPv6 literal; no scheme, port or path. */
fun isCleartextHost(host: String): Boolean = HOST_NAME.matches(host) || IPV6_LITERAL.matches(host)

private val HOST_NAME = Regex("""^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)*\.?$""")
private val IPV6_LITERAL = Regex("""^\[?[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*]?$""")
