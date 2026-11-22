package net.prototux.nothingeven.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.Notice
import net.prototux.nothingeven.ui.graph.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ActionTrackerTest {
    @Test
    fun aSecondRunOfTheSameActionIsRefusedWhileTheFirstRuns() = runTest {
        val tracker = ActionTracker(backgroundScope)
        val gate = CompletableDeferred<Unit>()
        var runs = 0

        assertTrue(tracker.run("a") { runs++; gate.await(); Outcome.Ok() })
        runCurrent()
        assertFalse(tracker.run("a") { runs++; Outcome.Ok() })
        assertTrue(tracker.status.value.isRunning("a"))

        gate.complete(Unit)
        runCurrent()
        assertEquals(1, runs)
        assertFalse(tracker.status.value.isRunning("a"))
        assertEquals(Notice("a", Outcome.Ok()), tracker.status.value.last)
    }

    @Test
    fun anExceptionBecomesAFailedNotice() = runTest {
        val tracker = ActionTracker(backgroundScope)
        tracker.run("boom") { error("radio on fire") }
        runCurrent()
        assertEquals(Notice("boom", Outcome.Failed("radio on fire")), tracker.status.value.last)
        assertTrue(tracker.status.value.running.isEmpty())
    }

    @Test
    fun runLatestRunsTheNewestWaitingBlockAfterTheCurrentOne() = runTest {
        val tracker = ActionTracker(backgroundScope)
        val gate = CompletableDeferred<Unit>()
        val ran = mutableListOf<Int>()

        tracker.runLatest("slider") { gate.await(); ran += 1; Outcome.Ok() }
        runCurrent()
        tracker.runLatest("slider") { ran += 2; Outcome.Ok() }
        tracker.runLatest("slider") { ran += 3; Outcome.Ok() }
        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf(1, 3), ran, "the first, then only the newest")
        assertFalse(tracker.status.value.isRunning("slider"))
    }

    @Test
    fun dismissClearsTheNotice() = runTest {
        val tracker = ActionTracker(backgroundScope)
        tracker.report("x", Outcome.Failed("no"))
        tracker.dismiss()
        assertEquals(null, tracker.status.value.last)
    }
}
