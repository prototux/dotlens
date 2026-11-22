package net.prototux.nothingeven.platform.android.link

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.device.g2.ring.R1Driver
import net.prototux.nothingeven.device.g2.ring.RingDiagnosis
import net.prototux.nothingeven.device.g2.ring.RingHealthStore
import net.prototux.nothingeven.platform.android.link.FakeDriver.Step
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class LinkSupervisorTest {
    private val summaries = mutableListOf<LinkSummary>()
    private val lock = FakeWakeLock()

    private fun supervisor(driver: FakeDriver) = LinkSupervisor(driver, lock, { summaries += it })

    @Test
    fun theWakeLockFollowsTheLinkState() = runTest {
        // g2cc fix 11: held while timers matter, released when nothing is scheduled.
        val driver = FakeDriver(Step.Hang)
        val job = launch { supervisor(driver).run() }
        runCurrent()
        assertFalse(lock.held, "Idle: nothing scheduled")

        driver.links(LinkState.Connecting, LinkState.Connecting)
        runCurrent()
        assertFalse(lock.held, "D26: the first connect waits in the Bluetooth stack, not on the CPU")
        driver.links(LinkState.Negotiating, LinkState.Connecting)
        runCurrent()
        assertTrue(lock.held, "setup runs engine timers")
        driver.links(LinkState.Ready, LinkState.Ready)
        runCurrent()
        driver.links(LinkState.Recovering, LinkState.Ready)
        runCurrent()
        assertTrue(lock.held, "one lens still linked")
        assertEquals(1, lock.acquisitions)
        driver.links(LinkState.Error, LinkState.Error)
        runCurrent()
        assertFalse(lock.held)

        driver.links(LinkState.Ready, LinkState.Ready)
        runCurrent()
        job.cancel()
        runCurrent()
        assertFalse(lock.held, "released when the service stops")
    }

    @Test
    fun unreachableGlassesNeverHoldTheCpuWhileTheStackWaits() = runTest {
        // Glasses off or out of range: the engine retries forever, the Bluetooth stack holds the pending
        // autoConnect, the CPU sleeps (decision D26).
        val driver = FakeDriver(Step.Hang)
        val job = launch { supervisor(driver).run() }
        runCurrent()
        driver.links(LinkState.Connecting, LinkState.Connecting)
        runCurrent()
        driver.links(LinkState.Recovering, LinkState.Connecting)
        runCurrent()
        driver.links(LinkState.Connecting, LinkState.Recovering)
        advanceTimeBy(10.seconds)
        assertFalse(lock.held, "cycling between Connecting and Recovering")
        assertEquals(0, lock.acquisitions)

        driver.links(LinkState.Negotiating, LinkState.Recovering)
        runCurrent()
        assertTrue(lock.held, "linked again")
        driver.links(LinkState.Ready, LinkState.Ready)
        runCurrent()
        job.cancel()
    }

    @Test
    fun aLostLinkKeepsTheCpuOnlyUntilTheReconnectIsHandedToTheStack() = runTest {
        val driver = FakeDriver(Step.Hang)
        val job = launch { supervisor(driver).run() }
        driver.links(LinkState.Ready, LinkState.Ready)
        runCurrent()
        driver.links(LinkState.Recovering, LinkState.Recovering)
        advanceTimeBy(LinkedWakePolicy.RECONNECT_HANDOFF - 1.seconds)
        driver.links(LinkState.Connecting, LinkState.Recovering)
        runCurrent()
        assertTrue(lock.held, "the engine's rate-limited reconnect still has to dial")
        advanceTimeBy(2.seconds)
        assertFalse(lock.held, "handoff over: the stack holds the pending connections")

        driver.links(LinkState.Recovering, LinkState.Connecting)
        advanceTimeBy(LinkedWakePolicy.RECONNECT_HANDOFF * 2)
        assertFalse(lock.held, "no new handoff without a link coming up first")
        assertEquals(1, lock.acquisitions)

        driver.links(LinkState.Ready, LinkState.Connecting)
        runCurrent()
        driver.links(LinkState.Error, LinkState.Error)
        runCurrent()
        assertFalse(lock.held, "nothing scheduled: released at once, no handoff")
        job.cancel()
    }

    @Test
    fun summariesAreReportedOnChangeOnly() = runTest {
        val driver = FakeDriver(Step.Hang)
        val job = launch { supervisor(driver).run() }
        runCurrent()
        driver.links(LinkState.Connecting, LinkState.Negotiating)
        runCurrent()
        driver.links(LinkState.Reviving, LinkState.Negotiating)
        runCurrent()
        driver.links(LinkState.Ready, LinkState.Probing)
        runCurrent()
        job.cancel()
        assertEquals(
            listOf(LinkPhase.Starting, LinkPhase.Connecting, LinkPhase.Connected),
            summaries.map { it.phase },
        )
    }

    @Test
    fun theRingRunsAlongsideTheGlassesAndCountsForTheWakeLock() = runTest {
        val driver = FakeDriver(Step.Hang)
        val ring = FakeRing(Step.Hang)
        val job = launch { LinkSupervisor(driver, lock, { summaries += it }, ring = ring).run() }
        runCurrent()
        assertTrue(ring.running, "the ring driver owns its own link next to the lenses")

        driver.links(LinkState.Error, LinkState.Error)
        ring.link(LinkState.Ready)
        runCurrent()
        assertTrue(lock.held, "an up ring link keeps its timers")
        assertEquals(LinkSummary(LinkPhase.NeedsAttention, "left, right", ring = LinkState.Ready), summaries.last())

        ring.link(LinkState.Recovering)
        runCurrent()
        assertTrue(lock.held, "a lost ring gets the same handoff as the lenses")
        advanceTimeBy(LinkedWakePolicy.RECONNECT_HANDOFF + 1.seconds)
        assertFalse(lock.held)

        job.cancel()
        runCurrent()
        assertFalse(ring.running)
    }

    @Test
    fun aRingHeldByAnotherAppDoesNotKeepTheCpuAwake() = runTest {
        // The official app holding the ring is the usual case (RING.md): the driver retries pairAuth forever,
        // which must not hold an all-night wake lock with the glasses off.
        val ring = R1Driver(SilentRingCentral(), RingPairing(), RingHealthStore.NONE)
        val driver = FakeDriver(Step.Hang)
        val job = launch { LinkSupervisor(driver, lock, { summaries += it }, ring = ring).run() }
        driver.links(LinkState.Recovering, LinkState.Recovering)
        advanceTimeBy(R1Driver.SESSION_TIMEOUT + 1.seconds)
        assertEquals(RingDiagnosis.HeldByAnotherApp, ring.details.value.diagnosis)

        advanceTimeBy(LinkedWakePolicy.RECONNECT_HANDOFF + R1Driver.HELD_RETRY * 3)
        assertFalse(lock.held, "a held ring waits like unreachable glasses")
        assertEquals(RingDiagnosis.HeldByAnotherApp, ring.details.value.diagnosis, "and is still retried")
        job.cancel()
    }

    @Test
    fun aCrashedRingIsRestartedWithoutTouchingTheGlasses() = runTest {
        val driver = FakeDriver(Step.Hang)
        val ring = FakeRing(Step.Throw, Step.Hang)
        val job = launch { LinkSupervisor(driver, lock, { summaries += it }, ring = ring).run() }
        runCurrent()
        assertEquals(1, ring.runs)
        assertTrue(summaries.none { it.phase == LinkPhase.Failed }, "a ring failure is logged, not shown as the glasses'")
        advanceTimeBy(LinkSupervisor.RESTART_DELAY + 1.seconds)
        assertEquals(2, ring.runs)
        assertEquals(1, driver.runs)
        job.cancel()
    }

    @Test
    fun theRingStopsWhenTheGlassesHaveNothingToRun() = runTest {
        val ring = FakeRing(Step.Hang)
        LinkSupervisor(FakeDriver(Step.Return), lock, { summaries += it }, ring = ring).run()
        assertFalse(ring.running)
        assertEquals(LinkPhase.NotPaired, summaries.last().phase)
    }

    @Test
    fun theWakePolicyIsSwappable() = runTest {
        // A policy that never holds the lock must be obeyed.
        val never = WakePolicy { links, wakeLock -> links.collect { wakeLock.release() } }
        val driver = FakeDriver(Step.Hang)
        val job = launch { LinkSupervisor(driver, lock, { summaries += it }, wakePolicy = never).run() }
        runCurrent()
        driver.links(LinkState.Ready, LinkState.Ready)
        runCurrent()
        assertFalse(lock.held)
        assertEquals(0, lock.acquisitions)
        job.cancel()
    }

    @Test
    fun nothingPairedEndsTheRun() = runTest {
        val driver = FakeDriver(Step.Return)
        supervisor(driver).run()
        assertEquals(LinkSummary(LinkPhase.NotPaired), summaries.last())
        assertEquals(1, driver.runs)
        assertFalse(lock.held)
    }

    @Test
    fun aCrashedDriverIsRestartedAfterTheDelay() = runTest {
        val driver = FakeDriver(Step.Throw, Step.Hang)
        val job = launch { supervisor(driver).run() }
        runCurrent()
        assertEquals(1, driver.runs)
        assertEquals(LinkSummary(LinkPhase.Failed, "boom"), summaries.last())
        advanceTimeBy(LinkSupervisor.RESTART_DELAY - 1.seconds)
        assertEquals(1, driver.runs)
        advanceTimeBy(2.seconds)
        assertEquals(2, driver.runs)
        job.cancel()
    }
}
