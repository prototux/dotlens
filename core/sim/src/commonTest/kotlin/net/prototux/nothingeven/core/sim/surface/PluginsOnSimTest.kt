package net.prototux.nothingeven.core.sim.surface

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GestureKind
import net.prototux.nothingeven.core.features.FeatureConfigSource
import net.prototux.nothingeven.core.features.FeatureHost
import net.prototux.nothingeven.core.features.FeatureRegistry
import net.prototux.nothingeven.core.features.menu.MenuFeature
import net.prototux.nothingeven.core.features.plugins.PluginHost
import net.prototux.nothingeven.core.features.plugins.PluginRegistry
import net.prototux.nothingeven.core.features.plugins.PluginState
import net.prototux.nothingeven.core.features.plugins.demo.PongGame
import net.prototux.nothingeven.core.features.plugins.demo.PongPlugin
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.sim.HubContainer
import net.prototux.nothingeven.core.sim.MenuEntry
import net.prototux.nothingeven.core.sim.surface.SurfaceOnSimTest.Companion.STEP
import net.prototux.nothingeven.core.sim.surface.SurfaceOnSimTest.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The plugin host and the demo plugin on the real G2 driver against the simulated glasses (PLAN P8 exit). */
class PluginsOnSimTest {
    private val registry = PluginRegistry(listOf(PongPlugin()))

    private fun TestScope.host(r: SurfaceOnSimTest.Rig): PluginHost =
        PluginHost(r.driver, registry, ProviderSet.Empty, timeSource = testScheduler.timeSource).also { backgroundScope.launch { it.run() } }

    private fun SurfaceOnSimTest.Rig.court(): HubContainer.Image? =
        glasses.view.value.hub?.containers?.get(PongPlugin.COURT) as? HubContainer.Image

    @Test
    fun theDemoRedrawsTheCourtAtTwoFramesASecondOrMore() = runTest {
        val r = connected()
        val host = host(r)
        host.start("pong")
        withTimeout(STEP) { host.states.first { it["pong"] is PluginState.Running } }
        delay(2.seconds)
        val first = assertNotNull(r.court()).paints
        delay(10.seconds)
        val painted = assertNotNull(r.court()).paints - first
        assertTrue(painted >= 20, "$painted court images in 10 s")
        val running = assertIs<PluginState.Running>(host.states.value["pong"])
        assertTrue(running.frames.fps >= 2.0, "measured ${running.frames.fps} fps")
        assertEquals(PluginRegistry.TOKEN_BASE, r.glasses.view.value.hub?.appToken)
        assertTrue("score" in r.glasses.view.value.hub?.text(PongPlugin.STATUS).orEmpty())
    }

    @Test
    fun swipesOnTheGlassesMoveThePaddleAndADoubleTapEndsThePlugin() = runTest {
        val r = connected()
        val host = host(r)
        host.start("pong")
        withTimeout(STEP) { r.glasses.view.first { (it.hub?.containers?.get(PongPlugin.COURT) as? HubContainer.Image)?.pixels != null } }
        val before = paddleTop(assertNotNull(r.court()?.pixels))
        repeat(2) {
            assertTrue(r.glasses.input(ForwardedInput.TextEvent(PongPlugin.STATUS, GestureKind.ScrollBottom)))
            // Two identical events within 250 ms are one gesture seen by both lenses (InboundRouter).
            delay(1.seconds)
        }
        delay(1.seconds)
        assertEquals(before + 2 * PongGame.PADDLE_STEP, paddleTop(assertNotNull(r.court()?.pixels)))

        assertTrue(r.glasses.input(ForwardedInput.DoubleClick))
        withTimeout(STEP) { host.states.first { it["pong"] == PluginState.Stopped } }
        assertEquals(null, r.glasses.view.value.hub, "the page was shut down")
    }

    @Test
    fun thePluginIsListedInTheGlassesMenuAndStartsFromIt() = runTest {
        val r = connected()
        val menu = MenuFeature(registry::menuEntries)
        val features = FeatureHost(r.driver, FeatureRegistry(listOf(menu)), ProviderSet.Empty, FeatureConfigSource { MutableStateFlow(emptyMap<String, SettingValue>()) }, timeSource = testScheduler.timeSource)
        backgroundScope.launch { features.run() }
        val shown = withTimeout(STEP) { r.glasses.view.first { v -> v.menu.entries.any { it.appId == PluginRegistry.TOKEN_BASE } }.menu }
        assertEquals(MenuEntry(PluginRegistry.TOKEN_BASE, "Pong input test"), shown.entries.last())
        assertEquals(emptyList<String>(), shown.problems)
        assertTrue(shown.entries.dropLast(1).none { it.label == "---" })

        val host = host(r)
        delay(1.seconds)
        assertTrue(r.glasses.openHubApp(PluginRegistry.TOKEN_BASE))
        withTimeout(STEP) { host.states.first { it["pong"] is PluginState.Running } }
        assertEquals(PluginRegistry.TOKEN_BASE, r.glasses.view.value.hub?.appToken)
    }

    @Test
    fun leavingThePageOnTheGlassesEndsThePlugin() = runTest {
        val r = connected()
        val host = host(r)
        host.start("pong")
        withTimeout(STEP) { host.states.first { it["pong"] is PluginState.Running } }
        delay(2.seconds)
        assertTrue(r.glasses.input(ForwardedInput.SystemExit))
        withTimeout(STEP) { host.states.first { it["pong"] == PluginState.ClosedOnGlasses } }
    }

    /** The first lit row in the paddle's column. */
    private fun paddleTop(court: SimImage): Int = (1 until court.height - 1).first { y -> court[PongGame.PADDLE_X + 1, y] == 15 }
}
