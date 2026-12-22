package net.prototux.dotlens.core.features.dashboard

import net.prototux.dotlens.core.device.DashboardLook
import net.prototux.dotlens.core.features.Feature
import net.prototux.dotlens.core.providers.settings.SettingField
import net.prototux.dotlens.core.providers.settings.SettingType
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.settings.SettingValues
import net.prototux.dotlens.core.providers.settings.SettingsSchema
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The widgets the phone feeds; their order is the push order on each refresh. */
enum class WidgetKind(val key: String) {
    Weather("weather"),
    Calendar("calendar"),
    Stocks("stocks"),
    News("news"),

    /** Placeholder: its content comes from the QuickList feature (P5). */
    QuickList("quicklist"),
}

internal data class DashboardConfig(
    val widgets: List<WidgetKind>,
    val refresh: Duration,
    val calendarDaysAhead: Int,
    val clearOnConnect: Boolean,
    val look: DashboardLook,
) {
    companion object {
        /** v1 never refreshed faster than once a minute (`DashboardNative.run`). */
        const val MIN_REFRESH_S = 60.0

        const val LAYOUT = "layout"
        const val PANE = "pane"
        const val DATE = "date_order"
        const val FAHRENHEIT = "fahrenheit"
        const val TWELVE_HOURS = "twelve_hours"

        val schema = SettingsSchema(
            listOf(
                Feature.enabledField(default = true),
                SettingField(
                    "widgets", SettingType.TextList, "Widgets",
                    default = SettingValue.TextList(WidgetKind.entries.map { it.key }),
                    choices = WidgetKind.entries.map { it.key },
                ),
                // v1 keys: [dashboard] refresh_s, clear_on_connect; [calendar] days_ahead.
                SettingField(
                    "refresh_s", SettingType.Real, "Refresh every (s)",
                    default = SettingValue.Real(300.0), range = MIN_REFRESH_S..86_400.0,
                ),
                SettingField(
                    "days_ahead", SettingType.Integer, "Calendar days ahead",
                    default = SettingValue.Integer(2), range = 1.0..31.0,
                ),
                SettingField(
                    "clear_on_connect", SettingType.Flag, "Clear old widget data on connect",
                    default = SettingValue.Flag(true),
                    help = "Removes what the official app left on the dashboard",
                ),
                // The G1's; the G2 keeps its own layout.
                choice(LAYOUT, "Layout", DashboardLook().layout),
                choice(PANE, "Large pane", DashboardLook().pane),
                choice(DATE, "Date", DashboardLook().date),
                SettingField(FAHRENHEIT, SettingType.Flag, "Fahrenheit", default = SettingValue.Flag(false)),
                SettingField(TWELVE_HOURS, SettingType.Flag, "12-hour clock", default = SettingValue.Flag(false)),
            ),
        )

        fun from(v: SettingValues) = DashboardConfig(
            widgets = v.list("widgets").mapNotNull { key -> WidgetKind.entries.firstOrNull { it.key == key } }.distinct(),
            refresh = v.real("refresh_s").seconds,
            calendarDaysAhead = v.int("days_ahead").toInt(),
            clearOnConnect = v.flag("clear_on_connect"),
            look = DashboardLook(
                enumValueOf(v.text(LAYOUT)), enumValueOf(v.text(PANE)), v.flag(FAHRENHEIT), v.flag(TWELVE_HOURS), enumValueOf(v.text(DATE)),
            ),
        )

        private inline fun <reified E : Enum<E>> choice(key: String, label: String, default: E) = SettingField(
            key, SettingType.Text, label, default = SettingValue.Text(default.name), choices = enumValues<E>().map { it.name },
        )
    }
}
