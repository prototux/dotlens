package net.prototux.dotlens.device.g2.ports

import g2.dashboard.TemperatureUnit
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.dotlens.core.device.CalendarItem
import net.prototux.dotlens.core.device.DashboardPort
import net.prototux.dotlens.core.device.DashboardWidget
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.StockQuote
import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.device.g2.link.StepAction
import net.prototux.dotlens.device.g2.link.StepOutcome
import net.prototux.dotlens.device.g2.protocol.CivilTime
import net.prototux.dotlens.device.g2.protocol.DashboardMessages
import net.prototux.dotlens.device.g2.protocol.ServiceTable
import net.prototux.dotlens.device.g2.protocol.StockData
import net.prototux.dotlens.device.g2.protocol.WeatherCondition
import net.prototux.dotlens.device.g2.transport.G2Reply
import net.prototux.dotlens.device.g2.transport.G2Request
import net.prototux.dotlens.device.g2.transport.G2Transport
import net.prototux.dotlens.device.g2.transport.ReplyKey
import net.prototux.dotlens.device.g2.transport.sendAll
import net.prototux.dotlens.device.g2.transport.toPortResult

/**
 * [DashboardPort] for the native dashboard (SID 1, `PROTOCOL_NATIVE.md` §2): weather in the status bar, then the
 * calendar, stock and news widgets, in the order of §2.4. The last accepted widget of each kind is kept for
 * revive. The glasses' news requests (cmd 11, cmd 3 `applyEvent`) arrive through
 * [onNewsWanted] and are served by [serveGlassesRequests], which the driver runs next to the link host.
 */
class G2DashboardPort(
    private val transport: G2Transport,
    private val wallClock: Clock,
    private val utcOffset: (Instant) -> Duration,
    private val timeout: Duration,
    private val log: (String) -> Unit = {},
) : DashboardPort {
    private class Question(val magic: Int, val packageId: Int)

    private val lock = Mutex()
    private val shown = mutableMapOf<WidgetKind, DashboardWidget>()
    private val news = G2NewsFeed(transport, wallClock, timeout, log)
    private val newsWanted = Channel<Unit>(Channel.CONFLATED)
    private val questions = Channel<Question>(Channel.UNLIMITED)
    private val clearDone = Channel<Unit>(Channel.CONFLATED)

    override suspend fun push(widgets: List<DashboardWidget>): PortResult = lock.withLock {
        val latest = widgets.associateBy { WidgetKind.of(it) }
        for (kind in WidgetKind.entries) {
            val widget = latest[kind] ?: continue
            val result = send(widget, FramePurpose.Content)
            if (result != PortResult.Ok) return@withLock result
            shown[kind] = widget
        }
        PortResult.Ok
    }

    /**
     * Wipes the dashboard data the glasses keep across reconnects (APP_REQUEST_CLEAR_ALL_DATA, §2.4), e.g. what the
     * official app left. That it wipes more than the news widget is inferred from its name.
     */
    override suspend fun clearAll(): PortResult = lock.withLock {
        val result = sendClearAll(FramePurpose.Content)
        if (result == PortResult.Ok) shown.clear()
        result
    }

    /** Revive step: every widget pushed so far goes out again on the new connection. */
    val reviveDashboard: StepAction = revive@{ lens ->
        if (lens != Lens.Right) return@revive StepOutcome.Skipped("dashboard is driven on the right lens")
        lock.withLock {
            if (shown.isEmpty()) return@withLock StepOutcome.Skipped("nothing pushed yet")
            when (val r = resend(FramePurpose.Init, WidgetKind.entries)) {
                PortResult.Ok -> StepOutcome.Passed
                else -> StepOutcome.Failed(r.toString())
            }
        }
    }

    /** The glasses' cmd 3 must be answered with APP_RECEIVE and their magic (`PROTOCOL_NATIVE.md` §2.5). */
    suspend fun answer(glassesMagic: Int, packageId: Int): G2Reply =
        transport.send(
            G2Request(ServiceTable.DASHBOARD, reply = ReplyKey.None, fixedMsgId = glassesMagic) {
                DashboardMessages.appReceive(it, packageId)
            },
        )

    /** The glasses' cmd 3, answered by [serveGlassesRequests]: the inbound router must not wait for the write. */
    fun onQuestion(glassesMagic: Int, packageId: Int) {
        questions.trySend(Question(glassesMagic, packageId))
    }

    /** The glasses want news (cmd 11 after the reader scrolled past the end, or a cmd 3 `applyEvent`). */
    fun onNewsWanted() {
        newsWanted.trySend(Unit)
    }

    /** The glasses answered a clear-all (cmd 14). */
    fun onClearAllDone() {
        clearDone.trySend(Unit)
    }

    /**
     * Serves [onQuestion] and [onNewsWanted] until cancelled. For news, the last pushed headlines go through the slot handshake again. Every
     * request is answered with the full set, whatever `requiredStartId`/`requiredCount` asked for, whose meaning
     * is unverified (v1 read the start id as 1-based).
     */
    suspend fun serveGlassesRequests(): Unit = coroutineScope {
        // Started at once: an answer that waits already goes out before the news it asks for.
        launch(start = CoroutineStart.UNDISPATCHED) {
            for (q in questions) {
                val reply = answer(q.magic, q.packageId)
                if (reply is G2Reply.Failed) log("dashboard answer failed: ${reply.result}")
            }
        }
        while (true) {
            newsWanted.receive()
            lock.withLock {
                val headlines = shown[WidgetKind.News] ?: return@withLock log("dashboard: glasses want news, none pushed yet")
                val result = send(headlines, FramePurpose.Content)
                if (result != PortResult.Ok) log("dashboard: news refill failed: $result")
            }
        }
    }

    private suspend fun send(widget: DashboardWidget, purpose: FramePurpose): PortResult = when (widget) {
        is DashboardWidget.Weather -> transport.send(request(purpose) { weather(it, widget) }).toPortResult()
        is DashboardWidget.Calendar -> transport.sendAll(calendarRequests(widget.events, purpose))
        is DashboardWidget.Stocks -> transport.sendAll(stockRequests(widget.quotes, purpose))
        is DashboardWidget.News -> news.push(widget.headlines, purpose)
        is DashboardWidget.Map -> PortResult.Unsupported
    }

    private suspend fun resend(purpose: FramePurpose, kinds: List<WidgetKind>): PortResult {
        for (kind in kinds) {
            val widget = shown[kind] ?: continue
            val result = send(widget, purpose)
            if (result != PortResult.Ok) return result
        }
        return PortResult.Ok
    }

    /**
     * §2.4 step 2: "wait for response 14, or 300 ms". Whether cmd 14 echoes our msgId is unknown, so it is not a
     * matched reply: the router signals it through [onClearAllDone].
     */
    private suspend fun sendClearAll(purpose: FramePurpose): PortResult {
        clearDone.tryReceive() // drops a late signal of an earlier clear (the channel holds at most one)
        val result = transport.send(
            G2Request(ServiceTable.DASHBOARD, reply = ReplyKey.None, timeout = timeout, purpose = purpose) {
                DashboardMessages.clearAll(it)
            },
        ).toPortResult()
        if (result == PortResult.Ok && withTimeoutOrNull(CLEAR_ALL_WAIT) { clearDone.receive() } == null) {
            log("dashboard: no clear-all response within $CLEAR_ALL_WAIT, going on")
        }
        return result
    }

    private fun weather(msgId: Int, w: DashboardWidget.Weather): ByteArray =
        DashboardMessages.weather(
            msgId,
            temperature = w.temperatureC.toFloat(),
            // DashboardWidget.Weather is in Celsius; the display unit is the display setting's (not sent yet).
            unit = TemperatureUnit.TEMP_UNIT_CELSIUS,
            type = WeatherCondition.typeOf(w.condition),
            updateTimeMs = wallClock.now().toEpochMilliseconds(),
            text = w.condition,
        )

    /** A complete slot set (slots 0..n-1), or the schedule-only clear when nothing is upcoming. */
    private fun calendarRequests(events: List<CalendarItem>, purpose: FramePurpose): List<G2Request> {
        val now = wallClock.now()
        val upcoming = events.filter { (it.end ?: it.start) >= now }.sortedBy { it.start }.take(MAX_EVENTS)
        if (upcoming.isEmpty()) return listOf(request(purpose) { DashboardMessages.scheduleClear(it) })
        val today = CivilTime.of(now, utcOffset(now)).epochDay
        return upcoming.mapIndexed { i, e ->
            val start = CivilTime.of(e.start, utcOffset(e.start))
            val time = if (start.epochDay == today) start.hhmm() else "${start.weekdayShort()} ${start.hhmm()}"
            val end = e.end ?: e.start
            val endLocal = end.epochSeconds + utcOffset(end).inWholeSeconds
            request(purpose) { DashboardMessages.schedule(it, i, upcoming.size, e.title, time, endLocal, e.location) }
        }
    }

    private fun stockRequests(quotes: List<StockQuote>, purpose: FramePurpose): List<G2Request> {
        val slots = quotes.take(MAX_STOCKS).map { it.toStockData() }
        if (slots.isEmpty()) return listOf(request(purpose) { DashboardMessages.stockClear(it) })
        return slots.mapIndexed { i, s -> request(purpose) { DashboardMessages.stock(it, i, slots.size, s) } }
    }

    private fun request(purpose: FramePurpose, build: (Int) -> ByteArray) =
        G2Request(ServiceTable.DASHBOARD, timeout = timeout, purpose = purpose, build = build)

    /** Push order of §2.4's connect flow; one entry per widget kind. */
    private enum class WidgetKind {
        Weather, Calendar, Stocks, News, Map;

        companion object {
            fun of(w: DashboardWidget): WidgetKind = when (w) {
                is DashboardWidget.Weather -> Weather
                is DashboardWidget.Calendar -> Calendar
                is DashboardWidget.Stocks -> Stocks
                is DashboardWidget.News -> News
                is DashboardWidget.Map -> Map
            }
        }
    }

    companion object {
        /** v1 pushed at most 8 upcoming events; the firmware's slot count is unverified on hardware. */
        const val MAX_EVENTS = 8

        /** v1 pushed at most 8 tickers; the firmware's slot count is unverified on hardware. */
        const val MAX_STOCKS = 8

        /** v1 waited 0.6 s for cmd 14 (§2.4 says 300 ms). Unverified on hardware. */
        val CLEAR_ALL_WAIT = 600.milliseconds
    }
}

/**
 * [StockQuote] has no chart, name or exchange yet. The previous close is derived from the change so the chart's
 * reference line (darkPrice) has a value (v1 did the same for providers without a chart).
 */
internal fun StockQuote.toStockData(): StockData = StockData(
    code = symbol,
    price = price.toFloat(),
    changePercent = changePercent.toFloat(),
    previousClose = if (changePercent > -100.0) (price / (1 + changePercent / 100)).toFloat() else null,
)
