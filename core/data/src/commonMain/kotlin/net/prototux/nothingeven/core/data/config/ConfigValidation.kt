package net.prototux.nothingeven.core.data.config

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

    rule(schemaVersion == AppConfig.SCHEMA_VERSION, "schema_version") { "$schemaVersion, expected ${AppConfig.SCHEMA_VERSION}" }

    inRange(display.brightness, 0..100, "display.brightness")
    inRange(display.headUpAngle, 0..60, "display.head_up_angle")
    inRange(display.hudHeight, 0..12, "display.hud_height")
    inRange(display.hudDepth, 0..2, "display.hud_depth")

    urls(listOf(weather.baseUrl), "weather.base_url")
    rule(weather.units in WEATHER_UNITS, "weather.units") { "'${weather.units}' is not one of $WEATHER_UNITS" }
    rule(weather.lat == null || weather.lat in -90.0..90.0, "weather.lat") { "${weather.lat} is not a latitude" }
    rule(weather.lon == null || weather.lon in -180.0..180.0, "weather.lon") { "${weather.lon} is not a longitude" }

    urls(news.feeds, "news.feeds")
    rule(news.maxItems >= 1, "news.max_items") { "must be at least 1" }

    rule(stocks.provider in STOCK_PROVIDERS, "stocks.provider") { "'${stocks.provider}' is not one of $STOCK_PROVIDERS" }
    if (stocks.provider == "custom") {
        rule("{symbol}" in stocks.customUrl, "stocks.custom_url") { "the custom provider needs a URL with {symbol}" }
    }

    urls(calendar.icsUrls, "calendar.ics_urls")
    rule(calendar.daysAhead >= 0, "calendar.days_ahead") { "must not be negative" }

    rule(dashboard.refreshS > 0, "dashboard.refresh_s") { "must be positive" }
    rule(dashboard.calendarRefreshS > 0, "dashboard.calendar_refresh_s") { "must be positive" }
    val unknownWidgets = dashboard.nativeWidgets - DashboardConfig.WIDGETS
    rule(unknownWidgets.isEmpty(), "dashboard.native_widgets") { "unknown $unknownWidgets, known ${DashboardConfig.WIDGETS}" }
    rule(dashboard.nativeWidgets.size == dashboard.nativeWidgets.toSet().size, "dashboard.native_widgets") { "duplicates" }

    rule(notifications.displaySeconds >= 1, "notifications.display_seconds") { "must be at least 1" }
    rule(notifications.allowedApps.none { it.isBlank() }, "notifications.allowed_apps") { "blank app id" }

    rule(evenCloud.features.none { it.isBlank() }, "even_cloud.features") { "blank feature id" }
    val badHosts = network.cleartextHosts.filterNot { HOST_NAME.matches(it) || IPV6_LITERAL.matches(it) }
    rule(badHosts.isEmpty(), "network.cleartext_hosts") { "$badHosts: host names only, no scheme, port or path" }
}

private val WEATHER_UNITS = setOf("metric", "imperial", "standard")
private val STOCK_PROVIDERS = setOf("yahoo", "stooq", "custom")
private val HOST_NAME = Regex("""^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)*\.?$""")
private val IPV6_LITERAL = Regex("""^\[?[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*]?$""")
