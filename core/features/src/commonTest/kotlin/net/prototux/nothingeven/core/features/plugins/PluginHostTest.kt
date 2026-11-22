package net.prototux.nothingeven.core.features.plugins

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.core.device.ContainerSurface
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GestureKind
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.Rect
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.device.plugins.HubMenuEntry
import net.prototux.nothingeven.core.providers.ProviderSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class PluginHostTest {
    /** Shows each gesture on its page and keeps the list; quits on a double tap. */
    private class Echo(override val id: String = "echo") : GlassesPlugin {
        val seen = mutableListOf<ForwardedInput>()
        var ended = false
        override val name = "Echo"
        override val icon = PluginIcon.Services
        override val page = listOf<Container>(Container.Text(1, "echo", Rect(0, 0, 576, 288), "ready", captureEvents = true))

        override suspend fun run(surface: ContainerSurface, context: PluginContext) {
            try {
                context.input.firstOrNull { e ->
                    seen += e
                    context.frames.text(1, e.toString())
                    e == ForwardedInput.DoubleClick
                }
            } finally {
                ended = true
            }
        }
    }

    private class Broken : GlassesPlugin {
        override val id = "broken"
        override val name = "Broken"
        override val icon = PluginIcon.Services
        override val page = listOf<Container>(Container.Text(1, "t", Rect(0, 0, 576, 288), "", captureEvents = true))

        override suspend fun run(surface: ContainerSurface, context: PluginContext) {
            delay(1.seconds)
            error("division by zero")
        }
    }

    private fun TestScope.host(driver: SurfaceDriver, vararg plugins: GlassesPlugin): PluginHost =
        PluginHost(driver, PluginRegistry(plugins.toList()), ProviderSet.Empty, timeSource = testScheduler.timeSource)
            .also { backgroundScope.launch { it.run() } }

    @Test
    fun aFirmwareUpdateStopsThePluginAndRefusesAStartUntilItHasFinished() = runTest {
        val driver = SurfaceDriver()
        val paused = MutableStateFlow(false)
        val host = PluginHost(driver, PluginRegistry(listOf(Echo())), ProviderSet.Empty, timeSource = testScheduler.timeSource, paused = paused)
            .also { backgroundScope.launch { it.run() } }
        host.start("echo")
        val page = driver.surface()
        host.states.first { it["echo"] is PluginState.Running }

        paused.value = true
        host.states.first { it["echo"] == PluginState.Stopped && page.closed }
        host.start("echo")
        assertEquals(PluginState.Unsupported(PluginHost.PAUSED), host.states.first { it["echo"] is PluginState.Unsupported }["echo"])
        assertEquals(1, driver.opened.value.size, "no page opened while paused")

        paused.value = false
        runCurrent() // the host sees the end of the update before the next start
        host.start("echo")
        driver.surface(1)
        host.states.first { it["echo"] is PluginState.Running }
    }

    @Test
    fun aStartedPluginGetsItsPageAndItsInputAndAQuitClosesThePage() = runTest {
        val driver = SurfaceDriver()
        val echo = Echo()
        val host = host(driver, echo)
        host.start("echo")
        val page = driver.surface()
        assertEquals(PluginRegistry.TOKEN_BASE, page.spec.appToken)
        assertEquals("Echo", page.spec.appName)
        page.gesture(ForwardedInput.TextEvent(1, GestureKind.ScrollBottom))
        delay(1.seconds)
        assertEquals("TextEvent(container=1, gesture=ScrollBottom)", page.texts[1])
        page.gesture(ForwardedInput.DoubleClick)
        host.states.first { it["echo"] == PluginState.Stopped && page.closed }
        assertEquals(listOf(ForwardedInput.TextEvent(1, GestureKind.ScrollBottom), ForwardedInput.DoubleClick), echo.seen)
    }

    @Test
    fun theGlassesMenuEntryStartsItsPlugin() = runTest {
        val driver = SurfaceDriver()
        val host = host(driver, Echo("first"), Echo("second"))
        driver.events.subscriptionCount.first { it > 0 }
        driver.events.emit(GlassesEvent.HubAppOpened(PluginRegistry.TOKEN_BASE + 1))
        assertEquals("Echo", driver.surface().spec.appName)
        host.states.first { it["second"] is PluginState.Running }
        assertEquals(PluginState.Stopped, host.states.value["first"])
    }

    @Test
    fun leavingThePageOnTheGlassesEndsThePlugin() = runTest {
        val driver = SurfaceDriver()
        val echo = Echo()
        val host = host(driver, echo)
        host.start("echo")
        driver.surface().closeOnGlasses()
        host.states.first { it["echo"] == PluginState.ClosedOnGlasses }
        assertEquals(listOf<ForwardedInput>(ForwardedInput.SystemExit), echo.seen)
        assertTrue(echo.ended)
    }

    @Test
    fun startingAnotherPluginStopsTheOneThatRuns() = runTest {
        val driver = SurfaceDriver()
        val a = Echo("a")
        val host = host(driver, a, Echo("b"))
        host.start("a")
        host.states.first { it["a"] is PluginState.Running }
        host.start("b")
        host.states.first { it["b"] is PluginState.Running }
        assertEquals(PluginState.Stopped, host.states.value["a"])
        assertTrue(driver.surface(0).closed)
        assertTrue(a.ended)
    }

    @Test
    fun stopEndsThePluginAndClosesItsPage() = runTest {
        val driver = SurfaceDriver()
        val host = host(driver, Echo())
        host.start("echo")
        host.states.first { it["echo"] is PluginState.Running }
        host.stop()
        host.states.first { it["echo"] == PluginState.Stopped }
        assertTrue(driver.surface().closed)
    }

    @Test
    fun aPluginThatThrowsIsReportedInPlainWordsAndItsPageClosed() = runTest {
        val driver = SurfaceDriver()
        val host = host(driver, Broken())
        host.start("broken")
        val failed = assertIs<PluginState.Failed>(host.states.first { it["broken"] is PluginState.Failed }["broken"])
        assertEquals("The plugin stopped with an error: division by zero", failed.reason)
        assertTrue(driver.surface().closed)
    }

    @Test
    fun glassesWithoutPagesOrAMissingPortAreUnsupported() = runTest {
        val plain = host(SurfaceDriver(surfaces = false), Echo())
        plain.start("echo")
        assertEquals("These glasses cannot show plugin pages.", assertIs<PluginState.Unsupported>(plain.states.first { it["echo"] is PluginState.Unsupported }["echo"]).reason)

        val needy = object : GlassesPlugin by Echo("needy") {
            override val requires = setOf(SettingsPort)
        }
        val driver = SurfaceDriver()
        val host = host(driver, needy)
        host.start("needy")
        val reason = assertIs<PluginState.Unsupported>(host.states.first { it["needy"] is PluginState.Unsupported }["needy"]).reason
        assertTrue("settings" in reason, reason)
        assertTrue(driver.opened.value.isEmpty())
    }

    @Test
    fun aPageTheGlassesRefuseIsAFailureThatSaysWhy() = runTest {
        val driver = SurfaceDriver().apply { openAnswer = PortResult.NotConnected }
        val host = host(driver, Echo())
        host.start("echo")
        val failed = assertIs<PluginState.Failed>(host.states.first { it["echo"] is PluginState.Failed }["echo"])
        assertEquals("The glasses are not connected.", failed.reason)
    }

    @Test
    fun theRegistryHandsOutMenuEntriesAndRefusesBadIds() {
        val registry = PluginRegistry(listOf(Echo("one"), Echo("two")))
        assertEquals(listOf(HubMenuEntry(10500, "Echo"), HubMenuEntry(10501, "Echo")), registry.menuEntries())
        assertEquals("two", registry.byToken(10501)?.plugin?.id)
        assertFailsWith<IllegalArgumentException> { PluginRegistry(listOf(Echo("x"), Echo("x"))) }
        assertFailsWith<IllegalArgumentException> { PluginRegistry(listOf(Echo("Not OK"))) }
    }

    @Test
    fun eachPluginOnlySeesItsOwnKeys() = runTest {
        val store = MemoryPluginStore()
        val a = store.scoped("a")
        a.put("best", "7")
        assertEquals("7", a.get("best"))
        assertEquals(null, store.scoped("b").get("best"))
        a.remove("best")
        assertEquals(null, a.get("best"))
    }

    @Test
    fun aPluginKeepsRunningUntilItReturns() = runTest {
        val driver = SurfaceDriver()
        val idle = object : GlassesPlugin by Echo("idle") {
            override suspend fun run(surface: ContainerSurface, context: PluginContext) = awaitCancellation()
        }
        val host = host(driver, idle)
        host.start("idle")
        delay(60.seconds)
        assertIs<PluginState.Running>(host.states.value["idle"])
    }
}
