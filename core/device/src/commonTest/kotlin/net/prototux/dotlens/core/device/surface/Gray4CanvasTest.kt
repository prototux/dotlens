package net.prototux.nothingeven.core.device.surface

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class Gray4CanvasTest {
    @Test
    fun packsTwoPixelsPerByteHighNibbleFirstAndPadsAnOddRow() {
        val c = Gray4Canvas(3, 2)
        c.set(0, 0, 0xA)
        c.set(1, 0, 0x5)
        c.set(2, 0, 0xF)
        c.set(0, 1, 1)
        assertContentEquals(byteArrayOf(0xA5.toByte(), 0xF0.toByte(), 0x10, 0x00), c.packed())
        assertEquals(4, Gray4Canvas.packedSize(3, 2))
    }

    @Test
    fun drawingIsClippedToTheCanvas() {
        val c = Gray4Canvas(4, 4)
        c.fillRect(-2, -2, 4, 4, 15)
        c.fillRect(3, 3, 10, 10, 7)
        c.set(9, 9, 15)
        assertEquals(15, c[0, 0])
        assertEquals(15, c[1, 1])
        assertEquals(0, c[2, 2])
        assertEquals(7, c[3, 3])
    }

    @Test
    fun aLevelAbove15IsRefused() {
        assertFailsWith<IllegalArgumentException> { Gray4Canvas(2, 2).set(0, 0, 16) }
    }
}
