package net.prototux.nothingeven.core.providers.assistant.lapin

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.audio.Pcm16k
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class MicFramesTest {
    @Test
    fun fiftyMillisecondChunksGoUpAsTwentyMillisecondFrames() = runTest {
        val chunks = (0 until 3).map { c -> Pcm16k(ShortArray(800) { (c * 800 + it).toShort() }) }
        val frames = flowOf(*chunks.toTypedArray()).frames().toList()
        assertEquals(List(7) { 320 } + 160, frames.map { it.samples.size }, "150 ms: seven full frames and a last 10 ms")
        assertContentEquals(ShortArray(2400) { it.toShort() }, frames.flatMap { it.samples.toList() }.toShortArray())
    }

    @Test
    fun aMicThatEndsOnAFrameBoundaryLeavesNoEmptyFrame() = runTest {
        assertEquals(listOf(320), flowOf(Pcm16k(ShortArray(100)), Pcm16k(ShortArray(220))).frames().toList().map { it.samples.size })
    }
}
