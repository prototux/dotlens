package net.prototux.nothingeven.ui.plugins

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.surface.FrameStats
import net.prototux.nothingeven.core.features.plugins.PluginIcon
import net.prototux.nothingeven.core.features.plugins.PluginState
import net.prototux.nothingeven.ui.graph.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginsModelTest {
    private class FakePlugins(state: PluginState?) : PluginsBackend {
        override val plugins = MutableStateFlow(listOf(PluginRow("pong", "Pong input test", PluginIcon.EvenHub, state)))
        val started = mutableListOf<String>()
        var stops = 0

        override fun start(id: String): Outcome {
            started += id
            return Outcome.Ok("Opening it on the glasses")
        }

        override fun stop(): Outcome {
            stops++
            return Outcome.Ok("Stopped")
        }
    }

    @Test
    fun aRunningPluginShowsItsFrameRateAndAStopButton() = runTest {
        val backend = FakePlugins(PluginState.Running(FrameStats(fps = 2.46, frames = 120)))
        val model = PluginsModel(backend, backgroundScope)
        val row = model.state.value.rows.single()
        assertEquals("Running on the glasses.", row.status)
        assertEquals("2.5 frames a second, 120 drawn", row.frames)
        assertTrue(row.running)
        model.stop()
        runCurrent()
        assertEquals(1, backend.stops)
    }

    @Test
    fun withoutGlassesThePluginIsListedWithAPlainReason() = runTest {
        val model = PluginsModel(FakePlugins(null), backgroundScope)
        val row = model.state.value.rows.single()
        assertEquals("Connect the glasses to start it.", row.status)
        assertFalse(row.running)
        assertNull(row.frames)
    }

    @Test
    fun aFailureIsShownAsAProblemAndUndeliveredFramesAreCounted() {
        val failed = PluginsModel.row(PluginRow("pong", "Pong", PluginIcon.EvenHub, PluginState.Failed("The glasses are not connected.")))
        assertTrue(failed.problem)
        assertEquals("The glasses are not connected.", failed.status)
        val lossy = PluginsModel.row(
            PluginRow("pong", "Pong", PluginIcon.EvenHub, PluginState.Running(FrameStats(fps = 1.0, frames = 3, failed = 2, lastError = PortResult.NotConnected))),
        )
        assertEquals("1.0 frames a second, 3 drawn, 2 not delivered", lossy.frames)
    }

    @Test
    fun startAndTheSettingsPlaceholder() = runTest {
        val backend = FakePlugins(PluginState.Stopped)
        val model = PluginsModel(backend, backgroundScope)
        model.start("pong")
        runCurrent()
        assertEquals(listOf("pong"), backend.started)
        assertEquals("Opening it on the glasses", (model.state.value.actions.last?.outcome as Outcome.Ok).detail)
        model.openSettings("pong")
        runCurrent()
        assertEquals("pong", model.state.value.settingsFor?.id)
        model.closeSettings()
        runCurrent()
        assertNull(model.state.value.settingsFor)
    }

    @Test
    fun everyIconHasItsDrawing() {
        PluginIcon.entries.forEach { assertTrue(PluginIcons.path(it).startsWith("M"), it.name) }
    }
}
