package net.prototux.nothingeven.cli

import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.device.TextPort
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.link.ScanFilter
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.RingSim
import net.prototux.nothingeven.core.sim.RingSimConfig
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.core.sim.input.FirmwareAction
import net.prototux.nothingeven.core.sim.input.GlassesInput
import net.prototux.nothingeven.core.sim.input.InputContext
import net.prototux.nothingeven.core.sim.ring.simGattRead
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.device.g2.input.CellSetting
import net.prototux.nothingeven.device.g2.input.G2Gestures
import net.prototux.nothingeven.device.g2.input.GestureCell
import net.prototux.nothingeven.device.g2.ring.R1Driver
import net.prototux.nothingeven.device.g2.ring.R1DriverConfig
import net.prototux.nothingeven.device.g2.ring.RingHealthStore

/**
 * `ne sim-ring`: the real G2 and R1 drivers against the simulated glasses and ring, in real time (I14). Pairs
 * both, registers the ring with the glasses, lets the ring fall asleep and wakes it with motion (no rescan), runs
 * every shortcut pattern on every source and prints what the simulated firmware executes and what reaches the
 * phone, then takes the glasses off and puts them on. Exit code 0 when every step had the expected effect.
 * The firmware model is the sim's (`FirmwareGestures`), unverified on hardware until capture C6.
 */
class SimRing(private val verbose: Boolean) {
    private val start = TimeSource.Monotonic.markNow()
    private var failures = 0

    private class Rig(
        val world: SimWorld,
        val glasses: GlassesSim,
        val ring: RingSim,
        val ringCentral: ScanCounter,
        val g2: G2Driver,
        val r1: R1Driver,
    )

    /** The ring must come back through its paired address, never a scan (fix 14). */
    private class ScanCounter(private val inner: BleCentral) : BleCentral by inner {
        var scans = 0

        override fun scan(filter: ScanFilter): Flow<Advert> = inner.scan(filter).also { scans++ }
    }

    fun run(): Int = runBlocking {
        val simScope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val world = SimWorld(simScope)
        val glasses = GlassesSim(world)
        val ring = RingSim(world, RingSimConfig(sleepAfterIdle = RING_IDLE, sleepWhileConnected = true))
        val pairing = pairing(glasses, ring)
        val ringCentral = ScanCounter(world.central())
        val r = Rig(
            world, glasses, ring, ringCentral,
            G2Driver(world.central(), pairing, QuietUnknownLog, g2Config()),
            R1Driver(ringCentral, pairing, RingHealthStore.NONE, R1DriverConfig(read = simGattRead, log = ::driverLog)),
        )
        val jobs = listOf(launch { r.g2.run() }, launch { r.r1.run() })

        step("glasses and ring connected") { glassesReady(r) && ringReady(r) }
        step("ring registered with the glasses") { registered(r) }
        step("ring sleeps, then wakes on motion without a rescan") { sleepsAndWakes(r) }
        step("shortcut matrix applied") { applyMatrix(r) }
        step("every pattern on every source") { runMatrix(r) }
        step("wear off and on") { wear(r) }

        jobs.forEach { it.cancelAndJoin() }
        simScope.cancel()
        println(if (failures == 0) "\nsim-ring: OK" else "\nsim-ring: $failures step(s) failed")
        if (failures == 0) 0 else 1
    }

    private suspend fun glassesReady(r: Rig): Boolean =
        within { r.g2.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }

    private suspend fun ringReady(r: Rig, timeout: Duration = STEP_TIMEOUT): Boolean {
        if (!within(timeout) { r.r1.status.first { it.link == LinkState.Ready } }) return false
        val s = r.r1.status.value
        say("  ring ${r.ring.addr}: battery ${s.battery} %, firmware ${s.firmware}, ${r.r1.details.value.diagnosis}")
        return s.battery != null
    }

    private suspend fun registered(r: Rig): Boolean {
        val result = r.r1.registerWith(r.g2)
        say("  RING_CONNECT_INFO: $result; the glasses now accept ${r.glasses.view.value.ring}")
        return result == PortResult.Ok && r.glasses.view.value.ring == r.ring.addr
    }

    private suspend fun sleepsAndWakes(r: Rig): Boolean {
        val asleep = within(RING_IDLE + STEP_TIMEOUT) {
            r.r1.status.first { it.link != LinkState.Ready }
            while (!r.ring.isAsleep()) delay(POLL)
        }
        say("  after ${RING_IDLE} idle the ring sleeps: link ${r.r1.status.value.link}")
        if (!asleep) return false
        r.ring.motion()
        say("  motion")
        // The next connect after the driver's back-off (5 s first) finds it awake.
        val back = ringReady(r, RECONNECT_TIMEOUT)
        say("  scans by the ring driver: ${r.ringCentral.scans}")
        return back && r.ringCentral.scans == 0
    }

    /** Ring long press opens QuickNote, the right touchpad's Teleprompt; the rest keep the firmware default. */
    private suspend fun applyMatrix(r: Rig): Boolean {
        val settings = r.g2.port(SettingsPort) ?: return false
        val refused = settings.apply(shortcuts(ShortcutConfig(InputSource.Ring, ShortcutPattern.SingleTap, ShortcutAction.Menu, Hand.Right)))
        say("  ring single tap = Menu: $refused (fixed by the firmware)")
        val result = settings.apply(shortcuts(*MATRIX.toTypedArray()))
        MATRIX.forEach { say("  ${it.source} ${it.pattern} = ${it.action}") }
        say("  sent: $result")
        return refused == PortResult.Unsupported && result == PortResult.Ok
    }

    /** Prints one row per cell; a forwarded event must decode in the driver, and only stock-forwarded cells forward. */
    private suspend fun runMatrix(r: Rig): Boolean = coroutineScope {
        if (r.g2.port(TextPort)?.show("ne sim-ring") != PortResult.Ok) return@coroutineScope false
        val input = GlassesInput(r.world, r.glasses)
        val decoded = MutableSharedFlow<ForwardedInput>(extraBufferCapacity = G2Gestures.cells.size * 2)
        val relay = launch(start = CoroutineStart.UNDISPATCHED) {
            r.g2.events.collect { if (it is ForwardedInput) decoded.emit(it) }
        }
        say("  %-14s %-18s %-9s %-18s %-18s %-18s %s".format("source", "pattern", "set", "dashboard", "in feature", "display off", "hub page -> phone"))
        var ok = true
        for (cell in G2Gestures.cells) {
            val received = async(start = CoroutineStart.UNDISPATCHED) { collectFor(decoded, GESTURE_GAP * 2) }
            val result = input.gesture(cell.source, cell.pattern, InputContext.HubPage)
            val got = received.await()
            ok = ok && got == result.forwarded && result.forwarded.isNotEmpty() == !cell.configureOnly && expected(input, cell)
            say(row(input, cell, got))
        }
        relay.cancel()
        ok
    }

    private fun row(input: GlassesInput, cell: GestureCell, forwarded: List<ForwardedInput>): String {
        fun at(c: InputContext) = label(input.action(cell.source, cell.pattern, c))
        val phone = forwarded.joinToString().ifEmpty { if (cell.configureOnly) "nothing (configure-only)" else "nothing" }
        return "  %-14s %-18s %-9s %-18s %-18s %-18s %s".format(
            cell.source, cell.pattern, cell.setting.short(), at(InputContext.Dashboard), at(InputContext.Feature),
            at(InputContext.DisplayOff), phone,
        )
    }

    /** The configured long presses run their app on the dashboard; the left touchpad keeps the default. */
    private fun expected(input: GlassesInput, cell: GestureCell): Boolean {
        if (cell.pattern != ShortcutPattern.LongPress) return true
        val configured = MATRIX.firstOrNull { it.source == cell.source }?.action
        val runs = input.action(cell.source, cell.pattern, InputContext.Dashboard)
        return configured == null || runs == FirmwareAction.Opens(configured)
    }

    private suspend fun wear(r: Rig): Boolean = coroutineScope {
        val events = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(STEP_TIMEOUT) {
                r.g2.events.filter { it is GlassesEvent.Wear }.takeWhile { it != GlassesEvent.Wear(true) }.toList()
            }
        }
        val sent = r.glasses.setWorn(false) && r.glasses.setWorn(true)
        val got = events.await()
        say("  glasses off, on: driver saw $got + Wear(on=true), wearing = ${r.g2.status.value.wearing}")
        sent && got == listOf(GlassesEvent.Wear(false)) && r.g2.status.value.wearing == true
    }

    private suspend fun collectFor(flow: Flow<ForwardedInput>, window: Duration): List<ForwardedInput> {
        val out = mutableListOf<ForwardedInput>()
        withTimeoutOrNull(window) { flow.collect { out += it } }
        return out
    }

    private fun shortcuts(vararg cells: ShortcutConfig) = SettingChange.Shortcuts(cells.toList())

    private fun label(a: FirmwareAction): String = when (a) {
        is FirmwareAction.Opens -> "opens ${a.app}"
        else -> a.toString()
    }

    private fun CellSetting.short(): String = when (this) {
        CellSetting.LongPressShortcut -> "shortcut"
        CellSetting.Fixed -> "fixed"
        CellSetting.NotApplicable -> "n/a"
    }

    private suspend fun within(timeout: Duration = STEP_TIMEOUT, block: suspend () -> Unit): Boolean =
        withTimeoutOrNull(timeout) { block() } != null

    private suspend fun step(name: String, block: suspend () -> Boolean) {
        say("== $name")
        val ok = block()
        if (!ok) failures++
        say("== $name: ${if (ok) "ok" else "FAILED"}")
    }

    private fun g2Config() = G2DriverConfig(
        utcOffset = { at -> ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(at.epochSeconds)).totalSeconds.seconds },
        engineClock = MonotonicClock(),
        log = ::driverLog,
    )

    private fun driverLog(line: String) {
        if (verbose || line.startsWith("R1:")) say("  $line")
    }

    private fun say(line: String) = println("[%7.3f s] %s".format(start.elapsedNow().inWholeMilliseconds / 1000.0, line))

    private fun pairing(glasses: GlassesSim, ring: RingSim) = object : PairingStore {
        private val p = Pairing(
            GlassesModel.G2,
            mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr),
            ring.addr,
            Clock.System.now(),
        )

        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) = Unit
        override suspend fun clear() = Unit
    }

    private object QuietUnknownLog : UnknownLog {
        override suspend fun record(frame: UnknownFrame) = Unit
    }

    private companion object {
        val STEP_TIMEOUT = 10.seconds

        /**
         * Ours: short so the demo sees the ring sleep, but longer than the driver's first back-off (5 s), or the woken
         * ring is asleep again before the reconnect. The R1's real idle delay is unknown (`RingSimConfig`).
         */
        val RING_IDLE = 8.seconds

        /** R1Driver's first back-off (5 s) plus the reconnect and session setup. */
        val RECONNECT_TIMEOUT = 20.seconds

        val POLL = 100.milliseconds

        /** Past the driver's 250 ms duplicate window (both lenses can report one gesture). */
        val GESTURE_GAP = 300.milliseconds

        val MATRIX = listOf(
            ShortcutConfig(InputSource.Ring, ShortcutPattern.LongPress, ShortcutAction.QuickNote, Hand.Right),
            ShortcutConfig(InputSource.RightTouchpad, ShortcutPattern.LongPress, ShortcutAction.Teleprompt, Hand.Right),
        )
    }
}
