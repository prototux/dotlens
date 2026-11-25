package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.console.ConsoleModel
import net.prototux.nothingeven.ui.graph.DebugBundle
import net.prototux.nothingeven.ui.graph.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ConsoleBundleTest {
    @Test
    fun theDebugBundleIsWrittenByThePlatformAndItsPlaceReported() = runTest {
        val graph = FakeGraph()
        var exports = 0
        graph.debugBundle = DebugBundle { Outcome.Ok("Downloads/nothingeven-debug.zip").also { exports++ } }
        val model = ConsoleModel(graph, backgroundScope)
        runCurrent()
        assertTrue(model.state.value.debugBundle)
        model.exportDebugBundle()
        runCurrent()
        assertEquals(1, exports)
        assertEquals(Outcome.Ok("Downloads/nothingeven-debug.zip"), model.state.value.actions.last?.outcome)
        assertTrue(graph.devices.calls.isEmpty(), "exporting touches no link")
    }

    @Test
    fun withoutABundleTheConsoleSaysSoAndAFailureIsShown() = runTest {
        val graph = FakeGraph()
        val model = ConsoleModel(graph, backgroundScope)
        runCurrent()
        assertFalse(model.state.value.debugBundle)
        model.exportDebugBundle()
        runCurrent()
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Unsupported)

        graph.debugBundle = DebugBundle { error("disk full") }
        val again = ConsoleModel(graph, backgroundScope)
        again.exportDebugBundle()
        runCurrent()
        assertEquals(Outcome.Failed("disk full"), again.state.value.actions.last?.outcome)
    }

    @Test
    fun theBackendErrorIsShownWithTheLinks() = runTest {
        val graph = FakeGraph()
        graph.devices.backendError.value = "Bluetooth is off"
        val model = ConsoleModel(graph, backgroundScope)
        runCurrent()
        assertEquals("Bluetooth is off", model.state.value.backendError)
    }
}
