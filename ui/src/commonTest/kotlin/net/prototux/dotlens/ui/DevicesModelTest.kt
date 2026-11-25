package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.ui.devices.DevicesModel
import net.prototux.nothingeven.ui.devices.GlassesCandidate
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DevicesModelTest {
    private val left = Advert(LEFT, "Even G2_32_L_SIM001", -50)
    private val right = Advert(RIGHT, "Even G2_32_R_SIM001", -55)
    private val ring = Advert(RING, "Even R1_SIM001", -70)

    @Test
    fun scanGroupsAdvertsAndStopsAfterItsDuration() = runTest {
        val graph = FakeGraph()
        graph.devices.adverts = flow {
            emit(left)
            delay(1.seconds)
            emit(right)
            emit(ring)
            awaitCancellation()
        }
        val model = DevicesModel(graph, backgroundScope, scanDuration = 10.seconds)
        model.startScan()
        runCurrent()
        assertTrue(model.state.value.scan.running)
        assertFalse(model.state.value.scan.results.glasses.single().complete)

        advanceTimeBy(2.seconds)
        val found = model.state.value.scan.results
        assertTrue(found.glasses.single().complete)
        assertEquals(listOf(ring), found.rings)

        advanceTimeBy(9.seconds)
        assertFalse(model.state.value.scan.running, "stopped by the timeout")
        assertTrue(model.state.value.scan.results.glasses.single().complete, "results kept")
    }

    @Test
    fun aFailingScanShowsItsError() = runTest {
        val graph = FakeGraph()
        graph.devices.adverts = flow { throw IllegalStateException("BlueZ is not running") }
        val model = DevicesModel(graph, backgroundScope)
        model.startScan()
        runCurrent()
        assertFalse(model.state.value.scan.running)
        assertEquals("BlueZ is not running", model.state.value.scan.error)
    }

    @Test
    fun aRestartedScanIsNotEndedByTheOldOne() = runTest {
        val graph = FakeGraph()
        graph.devices.adverts = flow { awaitCancellation() }
        val model = DevicesModel(graph, backgroundScope)
        model.startScan()
        runCurrent()
        model.startScan()
        runCurrent()
        assertTrue(model.state.value.scan.running)
    }

    @Test
    fun pairingSendsBothLensAddresses() = runTest {
        val graph = FakeGraph()
        val model = DevicesModel(graph, backgroundScope)
        model.pair(GlassesCandidate("32", left, right))
        runCurrent()
        assertEquals(listOf("pairGlasses $LEFT $RIGHT"), graph.devices.calls)
        assertEquals(LEFT, model.state.value.pairing?.lenses?.values?.first())
    }

    @Test
    fun anIncompletePairIsRefusedWithoutCallingTheBackend() = runTest {
        val graph = FakeGraph()
        val model = DevicesModel(graph, backgroundScope)
        model.pair(GlassesCandidate("32", left, null))
        runCurrent()
        assertTrue(graph.devices.calls.isEmpty())
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)
    }

    @Test
    fun switchingModeStopsTheScanAndClearsResults() = runTest {
        val graph = FakeGraph()
        graph.devices.adverts = flow {
            emit(left)
            awaitCancellation()
        }
        val model = DevicesModel(graph, backgroundScope)
        model.startScan()
        runCurrent()
        model.setMode(BackendMode.Simulator)
        runCurrent()
        val ui = model.state.value
        assertEquals(BackendMode.Simulator, ui.mode)
        assertFalse(ui.scan.running)
        assertTrue(ui.scan.results.glasses.isEmpty())
        assertEquals(listOf("scan", "setMode Simulator"), graph.devices.calls)
    }
}
