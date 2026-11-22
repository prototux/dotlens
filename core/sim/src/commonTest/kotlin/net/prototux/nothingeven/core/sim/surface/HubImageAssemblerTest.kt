package net.prototux.nothingeven.core.sim.surface

import net.prototux.nothingeven.core.device.navigate.Gray4Image
import net.prototux.nothingeven.core.sim.HubContainer
import net.prototux.nothingeven.device.g2.navigate.Bmp4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HubImageAssemblerTest {
    private val notes = mutableListOf<String>()
    private val assembler = HubImageAssembler { notes += it }
    private val container = HubContainer.Image(3, "img", 10, 4)
    private val levels = ByteArray(40) { (it % 16).toByte() }
    private val bmp = Bmp4.encode(Gray4Image(10, 4, levels))

    @Test
    fun chunksInAnyOrderMakeThePicture() {
        val a = bmp.copyOfRange(0, 100)
        val b = bmp.copyOfRange(100, bmp.size)
        val half = assembler.add(container, 7, bmp.size, 1, b)
        assertNull(half.pixels)
        assertFalse(half.complete)
        val whole = assembler.add(half, 7, bmp.size, 0, a)
        assertEquals(SimImage(10, 4, levels), whole.pixels)
        assertEquals(1, whole.paints)
        assertEquals(maxOf(a.size, b.size), whole.largestChunk)
        assertTrue(notes.isEmpty())
    }

    @Test
    fun aNewSessionStartsOver() {
        val first = assembler.add(container, 1, bmp.size, 0, bmp.copyOfRange(0, 100))
        val second = assembler.add(first, 2, bmp.size, 1, bmp.copyOfRange(100, bmp.size))
        assertNull(second.pixels, "the second push lacks its chunk 0")
    }

    @Test
    fun aHeaderlessImageIsNotPainted() {
        val raw = ByteArray(200)
        val shown = assembler.add(container, 1, raw.size, 0, raw)
        assertNull(shown.pixels)
        assertTrue(notes.single().contains("no BM signature"), notes.single())
    }

    @Test
    fun aBmpOfAnotherSizeThanItsContainerIsNotPainted() {
        val wide = Bmp4.encode(Gray4Image(12, 4, ByteArray(48)))
        assertNull(assembler.add(container, 1, wide.size, 0, wide).pixels)
        assertTrue("12x4 BMP for a 10x4 container" in notes.single())
        assertNotNull(assembler.add(container, 2, bmp.size, 0, bmp).pixels)
    }
}
