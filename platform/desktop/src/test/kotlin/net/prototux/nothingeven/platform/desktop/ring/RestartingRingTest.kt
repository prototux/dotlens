package net.prototux.nothingeven.platform.desktop.ring

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.DfuEngine
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.HealthRecord
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.RingDriver
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.link.LinkState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class RestartingRingTest {
    /** Each run takes the next step: fail after a while, return, or run until cancelled. */
    private class ScriptedRing(vararg steps: Pair<Duration, Boolean?>) : RingDriver {
        private val steps = ArrayDeque(steps.toList())
        var runs = 0
        override val status = MutableStateFlow(RingStatus(link = LinkState.Ready))
        override val health = emptyFlow<HealthRecord>()

        override suspend fun run() {
            runs++
            val (after, fails) = steps.removeFirstOrNull() ?: awaitCancellation()
            delay(after)
            if (fails == true) throw IllegalStateException("boom $runs")
            if (fails == null) awaitCancellation()
        }

        override suspend fun registerWith(glasses: GlassesDriver): PortResult = PortResult.Ok
        override fun dfu(): DfuEngine? = null
    }

    private fun TestScope.restarting(ring: RingDriver, log: MutableList<String>) =
        RestartingRing(ring, { log += it }, timeSource = testScheduler.timeSource)

    @Test
    fun failuresAreRetriedWithADoublingPause() = runTest {
        val crash = Duration.ZERO to true
        val ring = ScriptedRing(crash, crash, crash, Duration.ZERO to null)
        val log = mutableListOf<String>()
        val job = launch { restarting(ring, log).run() }
        runCurrent()
        assertEquals(1, ring.runs)
        advanceTimeBy(RestartingRing.RESTART_MIN + 1.milliseconds)
        assertEquals(2, ring.runs)
        advanceTimeBy(RestartingRing.RESTART_MIN * 2 + 1.milliseconds)
        assertEquals(3, ring.runs)
        advanceTimeBy(RestartingRing.RESTART_MIN * 4 - 1.seconds)
        assertEquals(3, ring.runs, "third pause is 20 s")
        advanceTimeBy(2.seconds)
        assertEquals(4, ring.runs)
        assertEquals(3, log.size)
        assertEquals(true, log.first().contains("boom 1"))
        job.cancel()
    }

    @Test
    fun aLongHealthyRunResetsThePause() = runTest {
        val crash = Duration.ZERO to true
        val ring = ScriptedRing(crash, crash, RestartingRing.RESTART_MAX to true, Duration.ZERO to null)
        val job = launch { restarting(ring, mutableListOf()).run() }
        advanceTimeBy(RestartingRing.RESTART_MIN * 3 + 1.milliseconds) // pauses 5 s + 10 s
        assertEquals(3, ring.runs)
        advanceTimeBy(RestartingRing.RESTART_MAX + RestartingRing.RESTART_MIN + 1.milliseconds)
        assertEquals(4, ring.runs, "back to the first pause, not 20 s")
        job.cancel()
    }

    @Test
    fun aReturnEndsTheRunAndCancellationIsNotAFailure() = runTest {
        val log = mutableListOf<String>()
        restarting(ScriptedRing(Duration.ZERO to false), log).run()
        assertEquals(emptyList(), log, "nothing paired: no restart")

        val hanging = ScriptedRing(10.minutes to null)
        val job = launch { restarting(hanging, log).run() }
        runCurrent()
        job.cancel()
        runCurrent()
        assertEquals(emptyList(), log)
        assertEquals(1, hanging.runs)
    }

    @Test
    fun everythingElseIsTheWrappedDriver() {
        val ring = ScriptedRing()
        assertSame(ring.status, RestartingRing(ring).status)
    }
}
