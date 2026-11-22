package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.console.ConsoleModel
import net.prototux.nothingeven.ui.graph.LogLine
import kotlin.test.Test
import kotlin.test.assertEquals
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
    fun longFramesAreCut() {
        val bytes = ByteArray(70) { it.toByte() }
        val hex = ConsoleModel.hex(bytes, 4)
        assertEquals("00 01 02 03 …", hex)
        assertEquals("00 01", ConsoleModel.hex(byteArrayOf(0, 1), 4))
    }
}
