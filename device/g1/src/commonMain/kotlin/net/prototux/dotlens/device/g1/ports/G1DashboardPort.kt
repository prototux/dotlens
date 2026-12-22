package net.prototux.dotlens.device.g1.ports

import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.dotlens.core.device.CalendarItem
import net.prototux.dotlens.core.device.DashboardLayout
import net.prototux.dotlens.core.device.DashboardLook
import net.prototux.dotlens.core.device.DashboardPane
import net.prototux.dotlens.core.device.DashboardPort
import net.prototux.dotlens.core.device.DashboardWidget
import net.prototux.dotlens.core.device.DateOrder
import net.prototux.dotlens.core.device.Headline
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.StockQuote
import net.prototux.dotlens.core.device.navigate.MapSize
import net.prototux.dotlens.device.g1.G1Frames
import net.prototux.dotlens.device.g1.G1Op
import net.prototux.dotlens.device.g1.G1Text
import net.prototux.dotlens.device.g1.G1Transport

/** The G1's dashboard (command 0x06): clock and weather, the calendar, and one large pane of the user's choice. */
internal class G1DashboardPort(
    private val transport: G1Transport,
    private val clock: Clock,
    private val utcOffset: (Instant) -> Duration,
    /** Another app of ours is on the lens: it needs the link more. */
    private val busy: () -> Boolean,
) : DashboardPort {
    private val lock = Mutex()
    private var look = DashboardLook()
    private var weather: DashboardWidget.Weather? = null

    override fun mapSize(layout: DashboardLayout): MapSize? = when (layout) {
        DashboardLayout.Full -> MapSize(296, 136)
        DashboardLayout.Dual -> MapSize(376, 136)
        DashboardLayout.Minimal -> null
    }

    override suspend fun configure(look: DashboardLook): PortResult = update {
        this.look = look
        transport.both(frame(MODE, head())).then { base() }
    }

    override suspend fun push(widgets: List<DashboardWidget>): PortResult = update {
        widgets.fold<DashboardWidget, PortResult>(PortResult.Ok) { r, w -> r.then { push(w) } }
    }

    /** Everything as if no source was chosen. */
    override suspend fun clearAll(): PortResult = update {
        weather = null
        base().then { parts(CALENDAR, NOT_CHOSEN) }.then { parts(STOCKS, NOT_CHOSEN) }.then { parts(NEWS, NOT_CHOSEN) }
    }

    /** The glasses' clock is only as good as the last time it was told. */
    suspend fun tick(): PortResult = if (busy()) PortResult.Ok else lock.withLock { base() }

    private suspend fun update(send: suspend () -> PortResult): PortResult {
        if (busy()) return PortResult.Rejected(null, "the glasses are busy with another app")
        return lock.withLock {
            send().then { transport.ask(Lens.Right, G1Frames.framed(G1Op.DASHBOARD_REFRESH, transport.seq(), 0x01)).let { PortResult.Ok } }
        }
    }

    private suspend fun push(w: DashboardWidget): PortResult = when (w) {
        is DashboardWidget.Weather -> {
            weather = w
            base()
        }
        is DashboardWidget.Calendar -> calendar(w.events)
        is DashboardWidget.News -> if (look.pane == DashboardPane.News) news(w.headlines) else PortResult.Ok
        is DashboardWidget.Stocks -> if (look.pane == DashboardPane.Stocks) stocks(w.quotes) else PortResult.Ok
        is DashboardWidget.Map -> if (look.pane == DashboardPane.Map) map(w) else PortResult.Ok
    }

    private suspend fun base(): PortResult {
        val now = clock.now()
        // The glasses know no time zones: they are given the local time as if it were UTC.
        val local = now + utcOffset(now)
        val seconds = local.epochSeconds
        val millis = local.toEpochMilliseconds()
        val w = weather
        return transport.both(
            frame(
                BASE,
                ByteArray(4) { (seconds shr (8 * it)).toByte() } + ByteArray(8) { (millis shr (8 * it)).toByte() } + G1Frames.bytes(
                    if (w == null) UNKNOWN else ICONS.getOrElse(w.condition) { 0 },
                    w?.temperatureC?.roundToInt()?.coerceIn(-99, 99) ?: UNKNOWN,
                    if (look.fahrenheit) 1 else 0,
                    if (look.twelveHours) 1 else 0,
                    when (look.date) {
                        DateOrder.MonthDay -> 0
                        DateOrder.YearMonthDay -> 1
                        DateOrder.DayMonth -> 2
                    },
                ),
            ),
        )
    }

    private suspend fun calendar(events: List<CalendarItem>): PortResult {
        if (events.isEmpty()) return parts(CALENDAR, NO_EVENTS)
        val list = events.take(MAX_EVENTS)
        val body = list.fold(G1Frames.bytes(EVENTS, list.size)) { b, e ->
            b + short(1, G1Text.field(e.title, TITLE)) + short(2, G1Text.label(time(e), SMALL)) + short(3, G1Text.field(e.location.orEmpty(), SMALL))
        }
        return parts(CALENDAR, body)
    }

    private fun time(e: CalendarItem): String {
        val now = clock.now()
        val today = (now + utcOffset(now)).epochSeconds.floorDiv(1.days.inWholeSeconds)
        val start = e.start + utcOffset(e.start)
        val prefix = when (val days = start.epochSeconds.floorDiv(1.days.inWholeSeconds) - today) {
            0L -> ""
            1L -> "Tmr "
            else -> if (days > 1) start.toString().substring(MONTH_DAY).replace('-', '/') + " " else ""
        }
        return prefix + listOfNotNull(start, e.end?.let { it + utcOffset(it) }).joinToString("-", transform = ::hours)
    }

    private fun hours(local: Instant): String {
        val minutes = local.epochSeconds.mod(1.days.inWholeSeconds).toInt() / 60
        val h = minutes / 60
        val shown = if (look.twelveHours) (h + 11) % 12 + 1 else h
        return "${shown.toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"
    }

    private suspend fun news(headlines: List<Headline>): PortResult {
        if (headlines.isEmpty()) return parts(NEWS, NOT_CHOSEN)
        return headlines.take(SLOTS).withIndex().fold<_, PortResult>(PortResult.Ok) { r, (i, h) ->
            val title = G1Text.field(h.title, HEADLINE)
            r.then { parts(NEWS, G1Frames.bytes(SHOWN, i + 1, UPDATE) + short(1, G1Text.field(h.source, SOURCE)) + G1Frames.bytes(2) + G1Frames.le16(title.size) + title) }
        }
    }

    private suspend fun stocks(quotes: List<StockQuote>): PortResult {
        if (quotes.isEmpty()) return parts(STOCKS, NOT_CHOSEN)
        return (0 until SLOTS).fold<_, PortResult>(PortResult.Ok) { r, i ->
            r.then { parts(STOCKS, G1Frames.bytes(SHOWN, i + 1) + (quotes.getOrNull(i)?.let(::stock) ?: G1Frames.bytes(DELETE))) }
        }
    }

    /** The last field is a picture of the day's course; there is no history to draw, so it is empty. */
    private fun stock(q: StockQuote): ByteArray {
        val symbol = G1Text.field(q.symbol, SMALL)
        val change = q.price - q.price / (1 + q.changePercent / 100)
        val up = if (q.changePercent >= 0) 1 else 0
        return G1Frames.bytes(UPDATE) + short(1, symbol) + short(2, symbol) + short(3, G1Text.label(decimals(q.price), NUMBER)) +
            short(4, G1Text.label(signed(change), NUMBER)) + short(5, G1Text.label(signed(q.changePercent) + "%", NUMBER)) +
            G1Frames.bytes(6, 1, up, 7, 0, 0)
    }

    private fun signed(v: Double) = (if (v < 0) "-" else "+") + decimals(abs(v))

    private fun decimals(v: Double): String {
        if (!v.isFinite()) return "--"
        val cents = round(abs(v) * 100).toLong()
        return (if (v < 0) "-" else "") + "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
    }

    private suspend fun map(w: DashboardWidget.Map): PortResult {
        val size = mapSize(look.layout) ?: return PortResult.Ok
        val m = w.image
        if (m.width != size.width || m.height != size.height) return PortResult.Rejected(null, "a ${m.width}x${m.height} map where ${size.width}x${size.height} fits")
        return transport.picture(split(MAP, G1Frames.bytes(2, 1) + G1Bitmap.pack(m) { it >= LIT }))
    }

    private suspend fun parts(sub: Int, vararg body: Int) = transport.both(split(sub, G1Frames.bytes(*body)))
    private suspend fun parts(sub: Int, body: ByteArray) = transport.both(split(sub, body))
    private fun split(sub: Int, body: ByteArray) = G1Frames.parts(G1Op.DASHBOARD, sub, head() + body, CHUNK) { transport.seq() }
    private fun frame(sub: Int, payload: ByteArray) = G1Frames.framed(G1Op.DASHBOARD, transport.seq(), sub, payload)

    /** Layout and pane, repeated in front of every widget. */
    private fun head() = G1Frames.bytes(
        look.layout.ordinal,
        when (look.pane) {
            DashboardPane.QuickNotes -> 0
            DashboardPane.Stocks -> 1
            DashboardPane.News -> 2
            DashboardPane.Calendar -> 3
            DashboardPane.Map -> 4
        },
    )

    private fun short(tag: Int, text: ByteArray) = G1Frames.bytes(tag, text.size) + text
    private inline fun PortResult.then(next: () -> PortResult): PortResult = if (this == PortResult.Ok) next() else this

    private companion object {
        /** Sub-commands of 0x06. */
        const val BASE = 1
        const val CALENDAR = 3
        const val STOCKS = 4
        const val NEWS = 5
        const val MODE = 6
        const val MAP = 7

        const val NOT_CHOSEN = 1
        const val NO_EVENTS = 2
        const val EVENTS = 3
        const val SHOWN = 2
        const val UPDATE = 1
        const val DELETE = 2

        const val UNKNOWN = 0xFF
        const val CHUNK = 180
        const val SLOTS = 4
        const val MAX_EVENTS = 8
        const val TITLE = 64
        const val SMALL = 32
        const val NUMBER = 16
        const val SOURCE = 40
        const val HEADLINE = 279
        const val LIT = 6

        /** `MM-dd` in `yyyy-MM-dd…`. */
        val MONTH_DAY = 5..9

        /** `WeatherCondition` names to the glasses' pictures. */
        val ICONS = mapOf(
            "Clear" to 0x10, "Clouds" to 2, "Drizzle" to 3, "HeavyDrizzle" to 4, "Rain" to 5, "HeavyRain" to 6, "Thunder" to 7,
            "Thunderstorm" to 8, "Snow" to 9, "Mist" to 0x0A, "Fog" to 0x0B, "Dust" to 0x0C, "Squalls" to 0x0D, "Tornado" to 0x0E,
            "FreezingRain" to 0x0F,
        )
    }
}
