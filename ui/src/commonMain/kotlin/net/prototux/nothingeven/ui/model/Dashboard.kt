package net.prototux.nothingeven.ui.model

/** A provider the user can pick for a widget. Even-cloud ones are hidden while the master switch is off. */
data class ProviderChoice(val id: String, val label: String, val evenCloud: Boolean = false)

/** The widgets of 2.4.1's dashboard that [net.prototux.nothingeven.core.device.DashboardWidget] covers. */
enum class WidgetKind(val label: String, val providers: List<ProviderChoice>) {
    Calendar(
        "Calendar",
        listOf(ProviderChoice("ics", "ICS feed"), ProviderChoice("caldav", "CalDAV"), ProviderChoice("device", "Phone calendar")),
    ),
    Weather(
        "Weather",
        listOf(
            ProviderChoice("open-meteo", "Open-Meteo"),
            ProviderChoice("openweathermap", "OpenWeatherMap"),
            ProviderChoice("even", "Even cloud", evenCloud = true),
        ),
    ),
    News("News", listOf(ProviderChoice("rss", "RSS feeds"), ProviderChoice("even", "Even cloud", evenCloud = true))),
    Stocks("Stocks", listOf(ProviderChoice("json", "JSON endpoint"), ProviderChoice("even", "Even cloud", evenCloud = true))),
    ;

    val defaultProvider: ProviderChoice get() = providers.first { !it.evenCloud }

    fun provider(id: String): ProviderChoice? = providers.firstOrNull { it.id == id }
}

data class WidgetSettings(val kind: WidgetKind, val enabled: Boolean = true, val provider: String = kind.defaultProvider.id)

data class DashboardSettings(
    /** In display order. */
    val widgets: List<WidgetSettings> = WidgetKind.entries.map { WidgetSettings(it) },
    val refreshMinutes: Int = DEFAULT_REFRESH_MINUTES,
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
