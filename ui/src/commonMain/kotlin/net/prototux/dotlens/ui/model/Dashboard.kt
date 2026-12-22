package net.prototux.dotlens.ui.model

import net.prototux.dotlens.core.device.DashboardLook

/**
 * A provider the user can pick for a widget. Even-cloud ones are hidden while the master switch is off.
 * [factoryId] is the `ProviderFactory.id` that implements it; null while none is built (Even cloud).
 */
data class ProviderChoice(val id: String, val label: String, val evenCloud: Boolean = false, val factoryId: String? = null)

/** The widgets of 2.4.1's dashboard that [net.prototux.dotlens.core.device.DashboardWidget] covers. */
enum class WidgetKind(val label: String, val providers: List<ProviderChoice>) {
    Calendar(
        "Calendar",
        listOf(
            ProviderChoice("ics", "ICS feed", factoryId = "ics"),
            ProviderChoice("caldav", "CalDAV", factoryId = "caldav"),
            ProviderChoice("device", "Phone calendar", factoryId = "phone"),
        ),
    ),
    Weather(
        "Weather",
        listOf(
            ProviderChoice("open-meteo", "Open-Meteo", factoryId = "open_meteo"),
            ProviderChoice("openweathermap", "OpenWeatherMap", factoryId = "openweather"),
            ProviderChoice("even", "Even cloud", evenCloud = true),
        ),
    ),
    News("News", listOf(ProviderChoice("rss", "RSS feeds", factoryId = "rss"), ProviderChoice("even", "Even cloud", evenCloud = true))),
    Stocks(
        "Stocks",
        listOf(
            ProviderChoice("json", "JSON endpoint", factoryId = "json"),
            // D33: the self-hosted caching proxy (server/stocks-proxy); its factory id is the providers writer's.
            ProviderChoice("proxy", "Stocks proxy (self-hosted)", factoryId = "stocks_proxy"),
            ProviderChoice("even", "Even cloud", evenCloud = true),
        ),
    ),
    ;

    /** The `ProviderKind.name` of the providers this widget reads. */
    val providerKindName: String get() = name.lowercase()

    val defaultProvider: ProviderChoice get() = providers.first { !it.evenCloud }

    fun provider(id: String): ProviderChoice? = providers.firstOrNull { it.id == id }
}

data class WidgetSettings(val kind: WidgetKind, val enabled: Boolean = true, val provider: String = kind.defaultProvider.id)

data class DashboardSettings(
    /** In display order. */
    val widgets: List<WidgetSettings> = WidgetKind.entries.map { WidgetSettings(it) },
    val refreshMinutes: Int = DEFAULT_REFRESH_MINUTES,
    /** Null until the user sets one; the weather widget then has nothing to show. */
    val weather: WeatherLocation? = null,
    /** Upper case, in display order, no duplicates. */
    val stockSymbols: List<String> = emptyList(),
    /** The G1's layout, large pane and units. */
    val look: DashboardLook = DashboardLook(),
) {
    fun widget(kind: WidgetKind): WidgetSettings = widgets.firstOrNull { it.kind == kind } ?: WidgetSettings(kind)

    fun update(kind: WidgetKind, change: (WidgetSettings) -> WidgetSettings): DashboardSettings =
        copy(widgets = widgets.map { if (it.kind == kind) change(it) else it })

    /** Moves [kind] one place up ([by] = -1) or down (+1); no-op at either end. */
    fun move(kind: WidgetKind, by: Int): DashboardSettings {
        val from = widgets.indexOfFirst { it.kind == kind }
        val to = from + by
        if (from < 0 || to !in widgets.indices) return this
        val list = widgets.toMutableList()
        list.add(to, list.removeAt(from))
        return copy(widgets = list)
    }

    fun withoutEvenCloud(): DashboardSettings = copy(
        widgets = widgets.map { w ->
            if (w.kind.provider(w.provider)?.evenCloud == true) w.copy(provider = w.kind.defaultProvider.id) else w
        },
    )

    companion object {
        const val DEFAULT_REFRESH_MINUTES = 15
        val REFRESH_CHOICES = listOf(5, 15, 30, 60)
    }
}

/** Where the weather widget reads the forecast for. Place-name search (geocoding) is not built yet. */
data class WeatherLocation(val latitude: Double, val longitude: Double, val name: String = "")

/** A text field's content turned into a value, or what is wrong with it. */
sealed interface Parsed<out T> {
    data class Ok<T>(val value: T) : Parsed<T>
    data class Bad(val problem: String) : Parsed<Nothing>
}

object DashboardInput {
    /** Exchange suffixes (`AIR.PA`), indices (`^GSPC`), FX and futures (`EURUSD=X`, `ES=F`), class shares (`BRK-B`). */
    private val SYMBOL = Regex("^[A-Z0-9^][A-Z0-9.^=\\-]{0,14}$")

    /** Blank latitude and longitude clear the location; a name alone is not enough until geocoding exists. */
    fun location(name: String, latitude: String, longitude: String): Parsed<WeatherLocation?> {
        if (latitude.isBlank() && longitude.isBlank()) {
            return if (name.isBlank()) Parsed.Ok(null) else Parsed.Bad("Enter the latitude and longitude too; place-name search comes later")
        }
        val lat = coordinate(latitude, 90.0) ?: return Parsed.Bad(badCoordinate("Latitude", 90))
        val lon = coordinate(longitude, 180.0) ?: return Parsed.Bad(badCoordinate("Longitude", 180))
        return Parsed.Ok(WeatherLocation(lat, lon, name.trim()))
    }

    /** Commas, spaces or new lines separate symbols; case is ignored and duplicates dropped. */
    fun symbols(text: String): Parsed<List<String>> {
        val symbols = text.split(',', ' ', '\n', '\t', ';').map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        val bad = symbols.filterNot { SYMBOL.matches(it) }
        return if (bad.isEmpty()) Parsed.Ok(symbols) else Parsed.Bad("Not a ticker symbol: ${bad.joinToString()}")
    }

    private fun coordinate(text: String, limit: Double): Double? =
        text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in -limit..limit }

    private fun badCoordinate(label: String, limit: Int) = "$label must be a number from -$limit to $limit (decimal degrees)"
}
