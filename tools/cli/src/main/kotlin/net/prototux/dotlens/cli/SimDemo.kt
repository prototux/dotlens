package net.prototux.dotlens.cli

import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.dotlens.core.device.CalendarItem
import net.prototux.dotlens.core.device.DashboardPort
import net.prototux.dotlens.core.device.DashboardWidget
import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.device.GlassesNotification
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.NotificationApp
import net.prototux.dotlens.core.device.NotificationPort
import net.prototux.dotlens.core.device.Pairing
import net.prototux.dotlens.core.device.PairingStore
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.UnknownFrame
import net.prototux.dotlens.core.device.UnknownLog
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.core.link.MonotonicClock
import net.prototux.dotlens.core.sim.GlassesSim
import net.prototux.dotlens.core.sim.SimRecord
import net.prototux.dotlens.core.sim.SimWorld
import net.prototux.dotlens.device.g2.G2Driver
import net.prototux.dotlens.device.g2.G2DriverConfig

/**
 * `dotlens sim-demo`: the real G2 driver and link engine against the simulated G2, in real time. Runs
 * connect -> init -> allow-list the demo app -> notification -> dashboard calendar -> link drop -> reconnect and prints every link
 * state transition. Exit code 0 when every step had the expected effect on the simulated glasses.
 */
class SimDemo(private val verbose: Boolean) {
    private val start = TimeSource.Monotonic.markNow()
    private val transitions = mutableListOf<String>()
    private var failures = 0

    fun run(): Int = runBlocking {
        // The sim's timers live in their own scope so the demo can stop them when it is done.
        val simScope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val world = SimWorld(simScope)
        val glasses = GlassesSim(world)
        val driver = G2Driver(world.central(), pairing(glasses), PrintingUnknownLog(), config())
        val job = launch { driver.run() }

        step("connect and init") { awaitReady(driver) }
        // As a user would in Settings > Notifications (D57): only allow-listed apps reach the glasses.
        step("allow the demo app") {
            driver.port(NotificationPort)!!.setAllowed(listOf(NotificationApp(DEMO_APP_ID, DEMO_APP_NAME, enabled = true))) == PortResult.Ok
        }
        step("notification") {
            val sent = driver.port(NotificationPort)!!.notify(notification())
            sent == PortResult.Ok && withTimeoutOrNull(STEP_TIMEOUT) {
                glasses.view.first { v -> v.notifications.shown.any { "Sim demo" in it } }
            } != null
        }
        step("dashboard calendar") {
            val pushed = driver.port(DashboardPort)!!.push(listOf(DashboardWidget.Calendar(calendar())))
            pushed == PortResult.Ok && glasses.view.value.dashboard.schedule.values.any { it.title == "Standup" }
        }
        step("link drop on the right lens") {
            world.faults.dropLink(glasses.right)
            withTimeoutOrNull(STEP_TIMEOUT) { driver.status.first { it.links[Lens.Right] != LinkState.Ready } } != null
        }
        step("reconnect") { awaitReady(driver, RECONNECT_TIMEOUT) }

        job.cancelAndJoin()
        val log = world.env.log()
        simScope.cancel()
        println("\nLink state transitions:")
        transitions.forEach { println("  $it") }
        printSimSummary(log)
        println(if (failures == 0) "\nsim-demo: OK" else "\nsim-demo: $failures step(s) failed")
        if (failures == 0) 0 else 1
    }

    /** What the simulated glasses did not handle: dropped frames and requests the sim does not model. */
    private fun printSimSummary(log: List<SimRecord>) {
        val drops = log.filterIsInstance<SimRecord.Dropped>().groupingBy { "${hex(it.service)} ${it.reason}" }.eachCount()
        val unmodelled = log.filterIsInstance<SimRecord.Unmodelled>().groupingBy { "${hex(it.service)} cmd ${it.command}" }.eachCount()
        println("\nSim: ${log.count { it is SimRecord.Received }} frames received, dropped $drops, unmodelled $unmodelled")
    }

    private fun hex(service: Int?) = service?.let { "%02x-%02x".format(it ushr 8, it and 0xFF) } ?: "?"

    private suspend fun step(name: String, block: suspend () -> Boolean) {
        say("== $name")
        val ok = block()
        if (!ok) failures++
        say("== $name: ${if (ok) "ok" else "FAILED"}")
    }

    private suspend fun awaitReady(driver: G2Driver, timeout: Duration = STEP_TIMEOUT): Boolean =
        withTimeoutOrNull(timeout) {
            driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } }
        } != null

    private fun config() = G2DriverConfig(
        utcOffset = { at -> ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(at.epochSeconds)).totalSeconds.seconds },
        engineClock = MonotonicClock(),
        log = ::onDriverLog,
    )

    private fun onDriverLog(line: String) {
        val transition = TRANSITION.matchEntire(line)
        if (transition != null) {
            transitions += "${elapsed()} $line"
            say(line)
        } else if (verbose) {
            say("  $line")
        }
    }

    private fun say(line: String) = println("${elapsed()} $line")

    private fun elapsed(): String = "[%7.3f s]".format(start.elapsedNow().inWholeMilliseconds / 1000.0)

    private fun pairing(glasses: GlassesSim) = object : PairingStore {
        private val p = Pairing(
            GlassesModel.G2,
            mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr),
            pairedAt = Clock.System.now(),
        )

        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) = Unit
        override suspend fun clear() = Unit
    }

    private inner class PrintingUnknownLog : UnknownLog {
        override suspend fun record(frame: UnknownFrame) {
            if (verbose) say("  unknown frame: $frame")
        }
    }

    private fun notification() = GlassesNotification(
        id = 1,
        appId = DEMO_APP_ID,
        appName = DEMO_APP_NAME,
        title = "Hello from the sim",
        body = "If you can read this, the notification path works.",
        postedAt = Clock.System.now(),
    )

    private fun calendar(): List<CalendarItem> {
        val now: Instant = Clock.System.now()
        return listOf(
            CalendarItem("Standup", now + 1.hours, now + 1.hours + 900.seconds, "Room 2"),
            CalendarItem("Lunch", now + 3.hours, null),
        )
    }

    private companion object {
        const val DEMO_APP_ID = "net.prototux.dotlens.demo"
        const val DEMO_APP_NAME = "Sim demo"
        val STEP_TIMEOUT = 10.seconds

        /** The engine rate-limits recovery to one connect cycle per 10 s (G2LinkConfig). */
        val RECONNECT_TIMEOUT = 30.seconds

        /** G2HostDelegate.onState's log line: `[Right] Connecting -> Negotiating: reason`. */
        val TRANSITION = Regex("""\[(Left|Right)] \w+ -> \w+.*""")
    }
}
