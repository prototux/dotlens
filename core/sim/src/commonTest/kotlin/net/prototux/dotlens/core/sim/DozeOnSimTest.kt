package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.TextPort
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * g2cc fix 11 end to end: the real driver and link engine waiting on the sim's [DozeTimer] (`G2DriverConfig.sleep`),
 * so a phone in Doze wakes 13-28 s late as g2cc measured (expectbugs report §2 fix 11). Shows what the wake lock is
 * for: the gaps reach the glasses, and a 28 s one ends an EvenHub page (the sim's 22 s session timeout).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DozeOnSimTest {
    private class Rig(val world: SimWorld, val glasses: GlassesSim, val driver: G2Driver, val logs: List<String>)

    private suspend fun TestScope.connected(): Rig {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
        val logs = mutableListOf<String>()
        val config = G2DriverConfig({ Duration.ZERO }, clock, clock, log = { logs += it }, sleep = DozeTimer(world)::sleep)
        val driver = G2Driver(world.central(), pairing(glasses), NO_UNKNOWN_LOG, config)
        backgroundScope.launch { driver.run() }
        withTimeout(STEP) { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }
        return Rig(world, glasses, driver, logs)
    }

    @Test
    fun dozeGapsReachTheGlassesAsLateKeepalivesWithoutABurstOrATeardown() = runTest {
        val r = connected()
        val start = r.world.env.now()
        val connectLines = r.logs.size
        delay(AWAKE_BASELINE)
        val awake = keepalives(r, after = start)
        assertTrue(gaps(awake).max() <= HUB_PERIOD * 1.5, "while awake the H2 bound (1.5 x period) holds: ${gaps(awake)}")

        val windows = DOZE_GAPS.map { gap ->
            val from = r.world.env.now()
            r.world.faults.doze(gap)
            delay(gap)
            delay(AWAKE_BETWEEN)
            from..from + gap
        }
        val times = keepalives(r, after = windows.first().start - HUB_PERIOD)
        for (w in windows) {
            assertTrue(times.none { it > w.start + IN_FLIGHT && it < w.endInclusive }, "nothing goes out while the phone dozes ($w)")
            // A burst would replay every missed beat (5 for 28 s); one late beat plus at most one grid beat is fine.
            val woke = times.count { it >= w.endInclusive && it < w.endInclusive + AWAKE_BETWEEN }
            assertTrue(woke in 1..2, "$woke keepalives after the window $w")
        }
        assertTrue(gaps(times).max() >= DOZE_GAPS.max() - IN_FLIGHT, "the 28 s window is a 28 s+ gap at the glasses: ${gaps(times)}")
        // The radio is unaffected and no ack was outstanding: a late host is not a dead link (decision I8).
        val transitions = r.logs.drop(connectLines).filter { " -> " in it }
        assertTrue(transitions.none { "-> Recovering" in it || "-> Connecting" in it }, transitions.toString())
        assertTrue(Lens.entries.all { r.driver.status.value.links[it] == LinkState.Ready })
    }

    @Test
    fun aTwentyEightSecondGapEndsTheHubPage() = runTest {
        val r = connected()
        assertEquals(PortResult.Ok, assertNotNull(r.driver.port(TextPort)).show("teleprompter line"))
        assertNotNull(r.glasses.view.value.hub, "page up")

        r.world.faults.doze(28.seconds)
        delay(28.seconds)
        assertEquals(1, r.glasses.view.value.slotDrops, "no e0-20 for > 22 s: the firmware drops the page (fix 11)")
    }

    @Test
    fun aThirteenSecondGapKeepsTheHubPage() = runTest {
        val r = connected()
        assertEquals(PortResult.Ok, assertNotNull(r.driver.port(TextPort)).show("teleprompter line"))

        r.world.faults.doze(13.seconds)
        delay(13.seconds + AWAKE_BETWEEN)
        assertEquals(0, r.glasses.view.value.slotDrops)
        assertNotNull(r.glasses.view.value.hub)
        assertTrue(Lens.entries.all { r.driver.status.value.links[it] == LinkState.Ready })
    }

    /** Arrival times of the EvenHub keepalive (`e0-20`, every 5 s on the right lens in both modes, decision I31). */
    private suspend fun keepalives(r: Rig, after: Duration): List<Duration> =
        r.world.env.log().filterIsInstance<SimRecord.Received>()
            .filter { it.at > after && it.peer == r.glasses.right.addr }
            .filter { G2Svc.sid(it.service) == G2Svc.EVENHUB && it.command == HubService.CMD_KEEPALIVE }
            .map { it.at }

    private fun gaps(times: List<Duration>): List<Duration> = times.zipWithNext { a, b -> b - a }

    private fun pairing(glasses: GlassesSim) = object : PairingStore {
        private val p = Pairing(
            GlassesModel.G2,
            mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr),
            pairedAt = Instant.fromEpochSeconds(1_700_000_000),
        )

        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) = Unit
        override suspend fun clear() = Unit
    }

    private companion object {
        val STEP = 60.seconds
        val HUB_PERIOD = 5.seconds
        val AWAKE_BASELINE = 60.seconds

        /** A keepalive due just before a window starts may still be on its way to the sim when it does. */
        val IN_FLIGHT = 100.milliseconds

        /** Shorter than [HUB_PERIOD], so at most one grid beat falls in it. */
        val AWAKE_BETWEEN = 2.seconds

        /** g2cc's measured Doze wake-ups on a 10 s cadence (expectbugs report §2 fix 11; :core:link DozeTest). */
        val DOZE_GAPS = listOf(13, 28, 20, 17, 25).map { it.seconds }

        val NO_UNKNOWN_LOG = object : UnknownLog {
            override suspend fun record(frame: UnknownFrame) = Unit
        }
    }
}
