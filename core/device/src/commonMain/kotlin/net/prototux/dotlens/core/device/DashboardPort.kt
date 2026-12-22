package net.prototux.dotlens.core.device

import kotlin.time.Instant
import net.prototux.dotlens.core.device.navigate.Gray4Image
import net.prototux.dotlens.core.device.navigate.MapSize

sealed interface DashboardWidget {
    data class Weather(val temperatureC: Double, val condition: String, val location: String? = null) : DashboardWidget
    data class Calendar(val events: List<CalendarItem>) : DashboardWidget
    data class News(val headlines: List<Headline>) : DashboardWidget
    data class Stocks(val quotes: List<StockQuote>) : DashboardWidget

    /** The surroundings of the wearer, who is in the middle. */
    data class Map(val image: Gray4Image) : DashboardWidget
}

/** How the G1 divides its dashboard, and what fills the large pane. */
enum class DashboardLayout { Full, Dual, Minimal }

enum class DashboardPane { QuickNotes, Stocks, News, Calendar, Map }

enum class DateOrder { MonthDay, YearMonthDay, DayMonth }

data class DashboardLook(
    val layout: DashboardLayout = DashboardLayout.Dual,
    val pane: DashboardPane = DashboardPane.QuickNotes,
    val fahrenheit: Boolean = false,
    val twelveHours: Boolean = false,
    val date: DateOrder = DateOrder.DayMonth,
)

data class CalendarItem(val title: String, val start: Instant, val end: Instant?, val location: String? = null)

data class Headline(val title: String, val source: String, val body: String? = null)

data class StockQuote(val symbol: String, val price: Double, val changePercent: Double)

interface DashboardPort : Port {
    /** Replaces what the dashboard shows for each widget type present in [widgets]. */
    suspend fun push(widgets: List<DashboardWidget>): PortResult

    /**
     * Wipes every widget's data on the glasses, including what another app left there (G2:
     * `APP_REQUEST_CLEAR_ALL_DATA`, `PROTOCOL_NATIVE.md` §2.4).
     */
    suspend fun clearAll(): PortResult

    /** Layout and formats, where the phone decides them (G1). Sent before the widgets. */
    suspend fun configure(look: DashboardLook): PortResult = PortResult.Unsupported

    /** Pixel size of [DashboardWidget.Map] in [layout]; null where there is no such widget. */
    fun mapSize(layout: DashboardLayout): MapSize? = null

    companion object Key : PortKey<DashboardPort>("dashboard")
}
