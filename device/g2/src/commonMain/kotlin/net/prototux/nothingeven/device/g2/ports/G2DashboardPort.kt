package net.prototux.nothingeven.device.g2.ports

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.CalendarItem
import net.prototux.nothingeven.core.device.DashboardPort
import net.prototux.nothingeven.core.device.DashboardWidget
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.link.StepAction
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.protocol.CivilTime
import net.prototux.nothingeven.device.g2.protocol.DashboardMessages
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.ReplyKey
import net.prototux.nothingeven.device.g2.transport.sendAll

/**
 * [DashboardPort] for the native dashboard (SID 1). Calendar only so far: weather, news and stocks have
 * schema-exact builders in v1 but are untested on hardware, and the weather temperature type is disputed
 * (float on the wire per v1, double in the proto), so a push containing them returns
 * [PortResult.Unsupported] and sends nothing.
 */
class G2DashboardPort(
    private val transport: G2Transport,
    private val wallClock: Clock,
    private val utcOffset: (Instant) -> Duration,
    private val timeout: Duration,
) : DashboardPort {
    private val lock = Mutex()
    private var calendar: List<CalendarItem>? = null

    override suspend fun push(widgets: List<DashboardWidget>): PortResult {
        if (widgets.any { it !is DashboardWidget.Calendar }) return PortResult.Unsupported
        val events = widgets.filterIsInstance<DashboardWidget.Calendar>().lastOrNull()?.events ?: return PortResult.Ok
        return lock.withLock {
            val result = transport.sendAll(calendarRequests(events))
            if (result == PortResult.Ok) calendar = events
            result
        }
    }

    /** Revive step: the schedule slots are re-pushed in full on the new connection. */
    val reviveDashboard: StepAction = revive@{ lens ->
        val events = lock.withLock { calendar } ?: return@revive StepOutcome.Skipped("nothing pushed yet")
        if (lens != Lens.Right) return@revive StepOutcome.Skipped("dashboard is driven on the right lens")
        when (val r = lock.withLock { transport.sendAll(calendarRequests(events, FramePurpose.Init)) }) {
            PortResult.Ok -> StepOutcome.Passed
            else -> StepOutcome.Failed(r.toString())
        }
    }

    /** The glasses' cmd 3 must be answered with APP_RECEIVE and their magic (`PROTOCOL_NATIVE.md` §2.5). */
    suspend fun answer(glassesMagic: Int, packageId: Int): G2Reply =
        transport.send(
            G2Request(ServiceTable.DASHBOARD, reply = ReplyKey.None, fixedMsgId = glassesMagic) {
                DashboardMessages.appReceive(it, packageId)
            },
        )

    /** A complete slot set (slots 0..n-1), or the schedule-only clear when nothing is upcoming. */
    private fun calendarRequests(events: List<CalendarItem>, purpose: FramePurpose = FramePurpose.Content): List<G2Request> {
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

    private fun request(purpose: FramePurpose, build: (Int) -> ByteArray) =
        G2Request(ServiceTable.DASHBOARD, timeout = timeout, group = GROUP, purpose = purpose, build = build)

    companion object {
        /** v1 pushed at most 8 upcoming events; the firmware's slot count is unverified on hardware. */
        const val MAX_EVENTS = 8
        private const val GROUP = "dashboard"
    }
}
