package net.prototux.nothingeven.platform.android.link

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.link.LinkState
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
        assertTrue(lock.held)
        driver.links(LinkState.Ready, LinkState.Ready)
        runCurrent()
        driver.links(LinkState.Recovering, LinkState.Ready)
        runCurrent()
        assertTrue(lock.held, "the recovery rate limit is a timer too")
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
