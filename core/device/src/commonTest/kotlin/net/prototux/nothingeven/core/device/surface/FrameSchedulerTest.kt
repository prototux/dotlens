package net.prototux.nothingeven.core.device.surface

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.core.device.ContainerSurface
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.Rect
import net.prototux.nothingeven.core.device.SurfaceSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class FrameSchedulerTest {
    /** Each call takes [latency] (the ack) and answers [answer]; calls are recorded in order. */
    private class FakeSurface(private val latency: Duration) : ContainerSurface {
        val calls = mutableListOf<String>()
        var answer: (String) -> PortResult = { PortResult.Ok }

        override val size = SurfaceSize(576, 288)
        override val input: Flow<ForwardedInput> = emptyFlow()

        override suspend fun close() = PortResult.Ok

        override suspend fun layout(containers: List<Container>) = call("layout ${containers.map { it.id }}")

        override suspend fun text(id: Int, text: String) = call("text $id $text")

        override suspend fun image(id: Int, gray4: ByteArray) = call("image $id ${gray4.size}")

        private suspend fun call(what: String): PortResult {
            delay(latency)
            calls += what
            return answer(what)
        }
    }

    private fun TestScope.scheduler(surface: FakeSurface, interval: Duration = Duration.ZERO): FrameScheduler =
        FrameScheduler(surface, testScheduler.timeSource, minFrameInterval = interval).also { s -> backgroundScope.launch { s.run() } }

    @Test
    fun updatesThatArriveWhileAFrameIsOnItsWayAreCoalescedToTheNewest() = runTest {
        val surface = FakeSurface(100.milliseconds)
        val frames = scheduler(surface)
        frames.text(1, "a")
        runCurrent()
        // "a" is being sent; b, c and d arrive during its ack and only d goes out next.
        frames.text(1, "b")
        frames.text(1, "c")
        frames.text(1, "d")
        delay(1.seconds)
        assertEquals(listOf("text 1 a", "text 1 d"), surface.calls)
        assertEquals(2, frames.stats.value.coalesced)
        assertEquals(2, frames.stats.value.frames)
    }

    @Test
    fun oneFrameSendsTheLayoutThenTextsThenImages() = runTest {
        val surface = FakeSurface(10.milliseconds)
        val frames = scheduler(surface)
        val page = listOf(Container.Text(1, "t", Rect(0, 0, 576, 40), "x", captureEvents = true), Container.Image(2, "i", Rect(0, 40, 4, 2)))
        frames.image(2, ByteArray(4))
        frames.layout(page)
        frames.text(1, "after")
        delay(1.seconds)
        assertEquals(listOf("layout [1, 2]", "text 1 after", "image 2 4"), surface.calls)
    }

    @Test
    fun aLayoutDropsTextsQueuedBeforeIt() = runTest {
        val surface = FakeSurface(10.milliseconds)
        val frames = scheduler(surface)
        frames.text(1, "old")
        frames.layout(listOf(Container.Text(1, "t", Rect(0, 0, 576, 40), "new", captureEvents = true)))
        delay(1.seconds)
        assertEquals(listOf("layout [1]"), surface.calls)
    }

    @Test
    fun fpsFollowsTheAckLatencyWhenTheDrawerIsFaster() = runTest {
        val surface = FakeSurface(250.milliseconds)
        val frames = scheduler(surface)
        val drawer = launch {
            var n = 0
            while (true) {
                frames.image(2, ByteArray(n++ % 7 + 1))
                delay(20.milliseconds)
            }
        }
        delay(10.seconds)
        drawer.cancel()
        // 250 ms per frame: 4 fps over the 5 s window.
        assertEquals(4.0, frames.stats.value.fps, 0.25)
        assertTrue(frames.stats.value.coalesced > 300)
    }

    @Test
    fun theFrameIntervalCapsTheRate() = runTest {
        val surface = FakeSurface(10.milliseconds)
        val frames = scheduler(surface, interval = 500.milliseconds)
        val drawer = launch {
            while (true) {
                frames.text(1, "x")
                delay(10.milliseconds)
            }
        }
        delay(10.seconds)
        drawer.cancel()
        assertEquals(2.0, frames.stats.value.fps, 0.25)
    }

    @Test
    fun fpsDecaysToZeroWhenNothingIsDrawn() = runTest {
        val surface = FakeSurface(10.milliseconds)
        val frames = scheduler(surface)
        frames.text(1, "x")
        delay(1.seconds)
        assertTrue(frames.stats.value.fps > 0.0)
        delay(10.seconds)
        assertEquals(0.0, frames.stats.value.fps)
    }

    @Test
    fun aDroppedLinkKeepsTheUpdateAndSendsItOnceTheLinkIsBack() = runTest {
        val surface = FakeSurface(10.milliseconds)
        var linked = false
        surface.answer = { if (linked) PortResult.Ok else PortResult.NotConnected }
        val frames = scheduler(surface)
        frames.text(1, "kept")
        delay(500.milliseconds)
        linked = true
        delay(3.seconds)
        assertEquals("text 1 kept", surface.calls.last())
        assertEquals(1, frames.stats.value.frames)
        assertEquals(PortResult.NotConnected, frames.stats.value.lastError)
    }

    @Test
    fun aRefusedUpdateIsDroppedAndTheRestOfTheFrameStillGoesOut() = runTest {
        val surface = FakeSurface(10.milliseconds)
        val refused = PortResult.Rejected(9, "evenhub: APP_REQUEST_UPGRADE_TEXT_DATA_FAILED")
        surface.answer = { if (it.startsWith("text")) refused else PortResult.Ok }
        val frames = scheduler(surface)
        frames.text(1, "bad")
        frames.image(2, ByteArray(2))
        delay(3.seconds)
        assertEquals(listOf("text 1 bad", "image 2 2"), surface.calls)
        assertEquals(refused, frames.stats.value.lastError)
        assertEquals(1, frames.stats.value.failed)
    }
}
