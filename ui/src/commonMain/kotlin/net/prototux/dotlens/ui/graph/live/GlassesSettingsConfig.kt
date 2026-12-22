package net.prototux.dotlens.ui.graph.live

import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.core.data.config.G1Config
import net.prototux.dotlens.core.data.config.InputConfig
import net.prototux.dotlens.core.device.DashboardLayout
import net.prototux.dotlens.core.device.DashboardLook
import net.prototux.dotlens.core.device.DashboardPane
import net.prototux.dotlens.core.device.DateOrder
import net.prototux.dotlens.core.device.SettingChange

/**
 * [this] config with a glasses setting the user applied: `[display]` for the settings feature, `[input]` (the
 * input feature's `<source>.<gesture>=<action>` cells and the dominant hand, decision I34) for the matrix.
 */
internal fun AppConfig.remember(change: SettingChange): AppConfig = when (change) {
    is SettingChange.Brightness -> copy(display = display.copy(brightness = change.level, autoBrightness = change.auto))
    is SettingChange.HeadUp -> copy(display = display.copy(headUp = change.enabled, headUpAngle = change.angle))
    is SettingChange.WearDetection -> copy(display = display.copy(wearDetection = change.on))
    is SettingChange.SilentMode -> copy(display = display.copy(silentMode = change.on))
    is SettingChange.Shortcuts -> copy(
        input = InputConfig(
            dominantHand = change.shortcuts.firstOrNull()?.dominantHand?.configName() ?: input.dominantHand,
            shortcuts = change.shortcuts.map { "${it.source.configName()}.${it.pattern.configName()}=${it.action.configName()}" },
        ),
    )
    is SettingChange.DisplayPosition -> if (change.preview) this else copy(g1 = g1.copy(height = change.height, depth = change.depth))
    is SettingChange.DoubleTap -> copy(g1 = g1.copy(doubleTap = change.action.configName()))
    is SettingChange.Language -> copy(g1 = g1.copy(language = change.code))
    // Kept by the glasses.
    is SettingChange.HeadLevel -> this
}

private val LAYOUTS = DashboardLayout.entries.associateBy { it.configName() }
private val PANES = mapOf(
    "notes" to DashboardPane.QuickNotes, "stocks" to DashboardPane.Stocks, "news" to DashboardPane.News,
    "calendar" to DashboardPane.Calendar, G1Config.MAP to DashboardPane.Map,
)
private val DATES = mapOf("mdy" to DateOrder.MonthDay, "ymd" to DateOrder.YearMonthDay, "dmy" to DateOrder.DayMonth)

/** The G1's dashboard: `[g1]`, with the units of `[dashboard]`. */
internal fun AppConfig.look(): DashboardLook = DashboardLook(
    layout = LAYOUTS[g1.dashboardLayout] ?: DashboardLayout.Dual,
    pane = PANES[g1.dashboardPane] ?: DashboardPane.QuickNotes,
    fahrenheit = !dashboard.celsius,
    twelveHours = !dashboard.clock24h,
    date = DATES[g1.dateOrder] ?: DateOrder.DayMonth,
)

internal fun AppConfig.withLook(l: DashboardLook): AppConfig = copy(
    g1 = g1.copy(
        dashboardLayout = l.layout.configName(),
        dashboardPane = PANES.entries.first { it.value == l.pane }.key,
        dateOrder = DATES.entries.first { it.value == l.date }.key,
    ),
    dashboard = dashboard.copy(celsius = !l.fahrenheit, clock24h = !l.twelveHours),
)
