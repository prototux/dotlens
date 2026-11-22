package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.console.ConsoleModel
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.LogLine
import net.prototux.nothingeven.ui.graph.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ConsoleModelTest {
    private fun at(s: Long) = Instant.fromEpochSeconds(s)

    @Test
    fun showsLinksMetricsAndNewestFirst() = runTest {
        val graph = FakeGraph()
        graph.devices.glasses.value = GlassesStatus(links = mapOf(Lens.Right to LinkState.Probing))
        graph.devices.ring.value = RingStatus(link = LinkState.Idle)
        graph.diagnostics.metrics.value = mapOf("Recovery" to 1, "BadTick" to 6)
        graph.diagnostics.log.value = listOf(LogLine(at(1), "first"), LogLine(at(2), "second"))
        graph.diagnostics.unknownFrames.value = listOf(
            UnknownFrame(at(1), GlassesModel.G2, 0x0D, 0x20, "2.2.2.208", byteArrayOf(1)),
            UnknownFrame(at(2), GlassesModel.G2, 0x5450, null, null, byteArrayOf(0x0A, 0xFF.toByte())),
        )
        val model = ConsoleModel(graph, backgroundScope)
        runCurrent()

        val ui = model.state.value
        assertEquals(listOf("Left lens" to null, "Right lens" to LinkState.Probing, "Ring" to LinkState.Idle), ui.links)
        assertEquals(listOf("BadTick" to 6, "Recovery" to 1), ui.metrics)
        assertEquals(listOf("second", "first"), ui.log.map { it.text })
        assertEquals(listOf("0x5450", "0x0D"), ui.unknownFrames.map { it.channel })
        assertEquals("0a ff", ui.unknownFrames[0].hex)
        assertEquals("-", ui.unknownFrames[0].command)
        assertEquals("?", ui.unknownFrames[0].firmware)
        assertEquals("0x20", ui.unknownFrames[1].command)

        model.clear()
        assertEquals(1, graph.diagnostics.cleared)
    }

    @Test
    fun decodedInputIsListedLiveNewestFirst() = runTest {
        val graph = FakeGraph()
        val model = ConsoleModel(graph, backgroundScope)
        runCurrent()
        graph.devices.events.emit(ForwardedInput.Click)
        graph.devices.events.emit(GlassesEvent.Unknown(0x0D, 0x20, byteArrayOf(1)))
        graph.devices.events.emit(ForwardedInput.ListSelect(container = 3, index = 2))
        graph.devices.events.emit(GlassesEvent.Wear(on = false))
        runCurrent()

        assertEquals(
            listOf("Wear: taken off", "List select: container 3, item 2", "Click"),
            model.state.value.input.map { it.text },
            "unknown frames have their own list",
        )
        model.clear()
        runCurrent()
        assertTrue(model.state.value.input.isEmpty())
    }

    @Test
    fun theInputListIsCapped() = runTest {
        val graph = FakeGraph()
        val model = ConsoleModel(graph, backgroundScope)
        runCurrent()
        repeat(ConsoleModel.INPUT_EVENTS + 5) { graph.devices.events.emit(ForwardedInput.Other(it)) }
        runCurrent()
        val input = model.state.value.input
        assertEquals(ConsoleModel.INPUT_EVENTS, input.size)
        assertEquals("Unmapped input event ${ConsoleModel.INPUT_EVENTS + 4}", input.first().text)
    }

    @Test
    fun simulatorControlsOnlyInSimulatorMode() = runTest {
        val graph = FakeGraph()
        val sim = FakeSimulator()
        graph.simulator = sim
        val model = ConsoleModel(graph, backgroundScope)
        runCurrent()
        assertFalse(model.state.value.simulator)

        graph.devices.mode.value = BackendMode.Simulator
        runCurrent()
        assertTrue(model.state.value.simulator)
        model.simulateWorn(true)
        runCurrent()
        model.simulateInput(ForwardedInput.DoubleClick, InputSource.Ring)
        runCurrent()
        assertEquals(listOf("worn true", "input DoubleClick Ring"), sim.calls)

        sim.answer = Outcome.Failed("Not delivered: no Hub page")
        model.simulateInput(ForwardedInput.Click)
        runCurrent()
        assertEquals(Outcome.Failed("Not delivered: no Hub page"), model.state.value.actions.last?.outcome)
    }

    @Test
    fun withoutASimulatorTheControlsSayNotAvailable() = runTest {
        val model = ConsoleModel(FakeGraph(), backgroundScope)
        model.simulateRingMotion()
        runCurrent()
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Unsupported)
    }

    @Test
    fun longFramesAreCut() {
        val bytes = ByteArray(70) { it.toByte() }
        val hex = ConsoleModel.hex(bytes, 4)
        assertEquals("00 01 02 03 …", hex)
        assertEquals("00 01", ConsoleModel.hex(byteArrayOf(0, 1), 4))
    }
}
