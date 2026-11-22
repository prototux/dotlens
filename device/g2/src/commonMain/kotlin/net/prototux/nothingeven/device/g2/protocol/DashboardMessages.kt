package net.prototux.nothingeven.device.g2.protocol

import g2.dashboard.AppResetClearAllDataMsg
import g2.dashboard.AppRespondToDashboard
import g2.dashboard.DashboardContent
import g2.dashboard.DashboardDataPackage
import g2.dashboard.DashboardReceiveFromApp
import g2.dashboard.Schedule
import g2.dashboard.Stock
import g2.dashboard.TemperatureUnit
import g2.dashboard.WeatherType
import g2.dashboard.eDashboardCommandId
import g2.dashboard.rScheduleWidget
import g2.dashboard.rStatusComponent
import g2.dashboard.rStockWidget
import g2.dashboard.rWeatherStatus
import g2.dashboard.rWidgetComponent

/** Native dashboard (SID 1, `PROTOCOL_NATIVE.md` §2). News has its own flow, see [NewsMessages]. */
object DashboardMessages {
    /**
     * `packageId` correlates a push with `Dashboard_Respond`; MentraOS always sends 1 and it works
     * (`PROTOCOL_NATIVE.md` §2, VERIFIED), so it need not increment.
     */
    const val PACKAGE_ID = 1

    /** Title/location cap of v1 `schedule_push`; the firmware limit is unverified on hardware. */
    const val SCHEDULE_TEXT_MAX = 60

    /** v1 `dashboard_weather` caps the condition text at 40; the firmware limit is unverified on hardware. */
    const val WEATHER_TEXT_MAX = 40

    /** v1 `dashboard_stock` caps; the firmware limits are unverified on hardware. */
    const val STOCK_CODE_MAX = 16
    const val STOCK_NAME_MAX = 40

    /** "max 185 data points" for the stock chart (§2.2, from a firmware string); unverified on hardware. */
    const val MAX_CHART_POINTS = 185

    /** `changingTrend` 0 flat / 1 up / 2 down: v1's mapping, UNKNOWN in §2.2. */
    const val TREND_FLAT = 0
    const val TREND_UP = 1
    const val TREND_DOWN = 2

    /** `scheduleAuthority` of every captured schedule push; its meaning is unknown. */
    private const val SCHEDULE_AUTHORITY = 1

    /** The `cmd` value of clear-all is unknown; 1 is v1's guess (0 would be omitted on the wire). */
    private const val CLEAR_ALL_CMD = 1

    /** APP_REQUEST_CLEAR_ALL_DATA `{1:13, 2:id, 15:{1:1}}`. Wipes at least the news widget. */
    fun clearAll(msgId: Int): ByteArray =
        DashboardDataPackage(
            commandId = eDashboardCommandId.APP_REQUEST_CLEAR_ALL_DATA,
            magicRandom = msgId,
            ResClearAllData = AppResetClearAllDataMsg(cmd = CLEAR_ALL_CMD),
        ).encode()

    /**
     * One schedule slot. Always push a complete set, slots 0..total-1 (§2 "Overwrite fully").
     * [endLocalEpoch] is the end time shifted by the local UTC offset: the glasses treat timestamps as local
     * time (v1 `schedule_push`).
     */
    fun schedule(msgId: Int, index: Int, total: Int, title: String, time: String, endLocalEpoch: Long, location: String?): ByteArray {
        require(index in 0 until total) { "slot $index outside 0 until $total" }
        val slot = Schedule(
            scheduleId = index + 1,
            title = title.take(SCHEDULE_TEXT_MAX),
            location = location.orEmpty().take(SCHEDULE_TEXT_MAX),
            time = time,
            endTimestamp = endLocalEpoch.toInt(),
        )
        val widget = rScheduleWidget(
            scheduleTotal = total,
            scheduleNum = index,
            schedule = slot,
            scheduleAuthority = SCHEDULE_AUTHORITY,
        )
        return pushWidget(msgId, rWidgetComponent(schedule = widget))
    }

    /** Schedule-only clear: total 0, no slot (§2, VERIFIED). */
    fun scheduleClear(msgId: Int): ByteArray =
        pushWidget(msgId, rWidgetComponent(schedule = rScheduleWidget(scheduleTotal = 0, scheduleNum = 0, scheduleAuthority = SCHEDULE_AUTHORITY)))

    /**
     * The status-bar weather (`rWeatherStatus`). The temperature is a protobuf float and [updateTimeMs] is epoch
     * milliseconds: a double made the firmware drop the whole push with PARAMETER_ERROR (LIVE, §2.2 and the v1
     * README "Corrected after the first hardware report").
     */
    fun weather(msgId: Int, temperature: Float, unit: TemperatureUnit, type: WeatherType, updateTimeMs: Long, text: String): ByteArray {
        val weather = rWeatherStatus(
            temperature = temperature,
            unit = unit,
            type = type,
            updateTime = updateTimeMs,
            weatherStatusString = text.take(WEATHER_TEXT_MAX),
        )
        return receive(msgId, DashboardContent(statusComponents = rStatusComponent(weather = weather)))
    }

    /**
     * One stock slot, paged like the schedule (§2.2: "All stocks received, reset counter"). Prices are floats
     * (LIVE, as the temperature). The chart keeps the newest [MAX_CHART_POINTS] points.
     */
    fun stock(msgId: Int, index: Int, total: Int, quote: StockData): ByteArray {
        require(index in 0 until total) { "slot $index outside 0 until $total" }
        val points = quote.intraday.takeLast(MAX_CHART_POINTS)
        val stock = Stock(
            stockCode = quote.code.take(STOCK_CODE_MAX),
            marketSuffix = quote.market,
            priceChangePercent = quote.changePercent,
            currentPrice = quote.price,
            companyName = quote.name.take(STOCK_NAME_MAX),
            dayHigh = quote.dayHigh ?: 0f,
            dayLow = quote.dayLow ?: 0f,
            openPrice = quote.open ?: 0f,
            changingTrend = trend(quote.changePercent),
            pointTotal = points.size,
            // 2.4.1 makes darkPrice one float (v1 sent a second copy of the series): read as the reference line,
            // the previous close (§2.2 INFERRED). Unverified on hardware.
            darkPrice = quote.previousClose ?: 0f,
            brightPrice = points,
        )
        return pushWidget(msgId, rWidgetComponent(stock = rStockWidget(stockTotal = total, stockNum = index, stock = stock)))
    }

    /** Stock clear: total 0, no slot, by analogy with the verified schedule clear. Unverified on hardware. */
    fun stockClear(msgId: Int): ByteArray =
        pushWidget(msgId, rWidgetComponent(stock = rStockWidget(stockTotal = 0, stockNum = 0)))

    /** Answer to the glasses' cmd 3: APP_RECEIVE with the glasses' own magic (§2.5, "the magic must equal"). */
    fun appReceive(glassesMagic: Int, packageId: Int): ByteArray =
        DashboardDataPackage(
            commandId = eDashboardCommandId.APP_RECEIVE,
            magicRandom = glassesMagic,
            appRespond = AppRespondToDashboard(packageId = packageId),
        ).encode()

    private fun trend(changePercent: Float): Int = when {
        changePercent > 0f -> TREND_UP
        changePercent < 0f -> TREND_DOWN
        else -> TREND_FLAT
    }

    // DashboardContent is a oneof in 2.4.1: one push carries either the status bar or one widget.
    private fun pushWidget(msgId: Int, widget: rWidgetComponent): ByteArray =
        receive(msgId, DashboardContent(widgetComponents = widget))

    private fun receive(msgId: Int, content: DashboardContent): ByteArray =
        DashboardDataPackage(
            commandId = eDashboardCommandId.Dashboard_Receive,
            magicRandom = msgId,
            dashboardReceive = DashboardReceiveFromApp(packageId = PACKAGE_ID, bashboardConfig = content),
        ).encode()
}

/** One stock slot as the glasses take it; null optional prices are left off the wire. */
data class StockData(
    val code: String,
    val price: Float,
    val changePercent: Float,
    val name: String = "",
    /** Exchange tag such as "US" or "HK" (§2.2 `marketSuffix`). */
    val market: String = "",
    val previousClose: Float? = null,
    val dayHigh: Float? = null,
    val dayLow: Float? = null,
    val open: Float? = null,
    /** Intraday prices, oldest first. */
    val intraday: List<Float> = emptyList(),
)
