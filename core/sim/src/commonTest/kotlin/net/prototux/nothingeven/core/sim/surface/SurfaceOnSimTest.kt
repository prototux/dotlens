package net.prototux.nothingeven.core.sim.surface

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.core.device.ContainerSurface
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GestureKind
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.Rect
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.device.surface.FrameScheduler
import net.prototux.nothingeven.core.device.surface.Gray4Canvas
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.HubContainer
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The real G2 driver's EvenHub surface against the simulated page, in virtual time. */
class SurfaceOnSimTest {
    internal class Rig(val world: SimWorld, val glasses: GlassesSim, val driver: G2Driver)

    private val status = Container.Text(1, "status", Rect(0, 0, 576, 40), "starting", captureEvents = true)
    private val menu = Container.ListBox(2, "menu", Rect(0, 40, 200, 100), listOf("one", "two", "three"))
    private val picture = Container.Image(3, "picture", Rect(288, 40, 288, 144))
    private val page = listOf(status, menu, picture)

    private suspend fun Rig.open(containers: List<Container> = page): ContainerSurface =
        assertIs<OpenResult.Opened>(driver.openSurface(SurfaceSpec("test", containers, appToken = 10500))).surface

    private fun Rig.image(id: Int): HubContainer.Image = assertIs<HubContainer.Image>(assertNotNull(glasses.view.value.hub).containers[id])

    @Test
    fun thePageAndItsContainersAreDrawnAsSent() = runTest {
        val r = connected()
        val surface = r.open()
        val hub = assertNotNull(r.glasses.view.value.hub)
        assertEquals(10500, hub.appToken)
        assertEquals(emptyList<String>(), hub.problems)
        assertEquals("starting", hub.text(1))
        assertEquals(listOf("one", "two", "three"), (hub.containers[2] as HubContainer.ListBox).items)

        assertEquals(PortResult.Ok, surface.text(1, "12:00:00"))
        assertEquals("12:00:00", r.glasses.view.value.hub?.text(1))
    }

    @Test
    fun anImageIsReassembledPixelForPixelFromChunksOfAtMost4096Bytes() = runTest {
        val r = connected()
        val surface = r.open()
        val canvas = Gray4Canvas(288, 144).apply {
            fillRect(0, 0, 288, 144, 2)
            strokeRect(10, 10, 100, 50, 15)
            set(287, 143, 9)
        }
        assertEquals(PortResult.Ok, surface.image(3, canvas.packed()))
        val shown = r.image(3)
        assertTrue(shown.complete)
        assertEquals(1, shown.paints)
        assertTrue(shown.largestChunk in 1..4096, "largest chunk ${shown.largestChunk} B")
        val pixels = assertNotNull(shown.pixels)
        assertEquals(SimImage(288, 144, ByteArray(288 * 144) { i -> canvas[i % 288, i / 288].toByte() }), pixels)
    }

    @Test
    fun gesturesOnThePageReachTheSurfaceAndASystemExitEndsIt() = runTest {
        val r = connected()
        val surface = r.open()
        val got = async(start = CoroutineStart.UNDISPATCHED) { surface.input.toList() }
        delay(1.seconds)
        assertTrue(r.glasses.input(ForwardedInput.TextEvent(1, GestureKind.ScrollBottom)))
        assertTrue(r.glasses.input(ForwardedInput.ListSelect(2, 1)))
        assertTrue(r.glasses.input(ForwardedInput.Click))
        delay(1.seconds)
        assertTrue(r.glasses.input(ForwardedInput.SystemExit))
        val events = withTimeout(STEP) { got.await() }
        assertEquals(
            listOf(ForwardedInput.TextEvent(1, GestureKind.ScrollBottom), ForwardedInput.ListSelect(2, 1), ForwardedInput.Click, ForwardedInput.SystemExit),
            events,
        )
        assertIs<PortResult.Rejected>(surface.text(1, "too late"))
    }

    @Test
    fun aPageTheG2CannotPaintIsRefusedAndNothingIsLaunched() = runTest {
        val r = connected()
        val twoCaptures = listOf(status, menu.copy(captureEvents = true))
        val result = assertIs<OpenResult.Failed>(r.driver.openSurface(SurfaceSpec("bad", twoCaptures))).result
        assertTrue("exactly one" in assertIs<PortResult.Rejected>(result).detail)
        assertEquals(null, r.glasses.view.value.hub)
    }

    @Test
    fun theKeepaliveHoldsThePageOpenAndALostLinkLaysItOutAgain() = runTest {
        val r = connected()
        val surface = r.open()
        val canvas = Gray4Canvas(288, 144).apply { fillRect(20, 20, 40, 40, 12) }
        surface.image(3, canvas.packed())
        surface.text(1, "before the drop")
        // Longer than the sim's 22 s Hub timeout: only the keepalive keeps the page.
        delay(40.seconds)
        assertEquals(0, r.glasses.view.value.slotDrops)

        r.world.faults.dropLink(r.glasses.right)
        withTimeout(STEP) { r.glasses.view.first { v -> (v.hub?.containers?.get(3) as? HubContainer.Image)?.pixels != null } }
        assertEquals("before the drop", r.glasses.view.value.hub?.text(1))
        assertEquals(12, assertNotNull(r.image(3).pixels)[30, 30])
        assertEquals(PortResult.Ok, surface.text(1, "after the drop"))
    }

    @Test
    fun theMeasuredRateOfAFullContainerRefreshMatchesTheFrameTime() = runTest {
        val r = connected()
        val surface = r.open()
        val frames = FrameScheduler(surface, testScheduler.timeSource)
        val pump = launch { frames.run() }
        val drawer = launch {
            val canvas = Gray4Canvas(288, 144)
            var x = 0
            while (true) {
                canvas.clear()
                canvas.fillRect(x++ % 280, 60, 8, 8, 15)
                frames.image(3, canvas.packed())
                delay(50.milliseconds)
            }
        }
        delay(20.seconds)
        drawer.cancel()
        pump.cancel()
        // 288x144 is a 20854 B BMP: 6 chunks of 18 packets 10 ms apart plus a 176 ms ack each (G2_BLE_PROTOCOL.md §9),
        // about 2 s a frame on the sim. The PLAN P8 exit asks >= 2 fps for a full-container refresh (D15): see status.
        val stats = frames.stats.value
        val frameTime = assertNotNull(stats.lastFrame)
        val expected = 1000.0 / frameTime.inWholeMilliseconds
        // The meter counts whole frames in a 5 s window, so at ~0.5 fps it reads 2 or 3 frames: +-50 %.
        assertTrue(stats.fps in expected * 0.5..expected * 1.5, "fps ${stats.fps}, one frame takes $frameTime")
        val painted = r.image(3).paints
        val possible = (20_000 / frameTime.inWholeMilliseconds).toInt()
        assertTrue(painted in possible - 2..possible + 1, "$painted paints in 20 s at $frameTime a frame")
        assertEquals(0, stats.failed)
    }

    companion object {
        val STEP = 60.seconds

        internal suspend fun TestScope.connected(): Rig {
            val world = SimWorld(backgroundScope, testScheduler.timeSource)
            val glasses = GlassesSim(world)
            val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
            val driver = G2Driver(world.central(), EvenAiRig.pairing(glasses), EvenAiRig.NO_UNKNOWN_LOG, G2DriverConfig({ Duration.ZERO }, clock, clock))
            backgroundScope.launch { driver.run() }
            withTimeout(STEP) { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }
            return Rig(world, glasses, driver)
        }
    }
}
