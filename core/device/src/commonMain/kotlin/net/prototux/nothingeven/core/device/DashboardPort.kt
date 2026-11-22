package net.prototux.nothingeven.core.device

import kotlin.time.Instant

sealed interface DashboardWidget {
    data class Weather(val temperatureC: Double, val condition: String, val location: String? = null) : DashboardWidget
    data class Calendar(val events: List<CalendarItem>) : DashboardWidget
    data class News(val headlines: List<Headline>) : DashboardWidget
    data class Stocks(val quotes: List<StockQuote>) : DashboardWidget
}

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

    companion object Key : PortKey<DashboardPort>("dashboard")
}
