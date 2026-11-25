package net.prototux.nothingeven.device.g2.navigate

import net.prototux.nothingeven.core.device.navigate.Gray4Image
import net.prototux.nothingeven.core.device.navigate.TurnSign
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class Bmp4AndSignsTest {
    @Test
    fun theBmpHasTheMeasuredHeaderAndRoundTrips() {
        // 5 px wide: odd width and a padded row (3 B of pixels -> 4 B stride).
        val img = Gray4Image(5, 3, ByteArray(15) { (it % 16).toByte() })
        val bmp = Bmp4.encode(img)

        assertEquals('B'.code.toByte(), bmp[0])
        assertEquals('M'.code.toByte(), bmp[1])
        assertEquals(118, bmp[10].toInt()) // bfOffBits (G2_BLE_PROTOCOL.md §6.5)
        assertEquals(4, bmp[28].toInt()) // biBitCount
        assertEquals(Bmp4.HEADER_BYTES + 4 * 3, bmp.size)
        assertEquals(bmp.size, Bmp4.size(5, 3))
        // Palette entry 15 is white.
        assertEquals(0xFF, bmp[54 + 15 * 4].toInt() and 0xFF)
        // Bottom-up: the first stored row is the image's last one (levels 10..14).
        assertEquals(0xAB, bmp[118].toInt() and 0xFF)

        val back = Bmp4.decode(bmp)!!
        assertEquals(5, back.width)
        assertEquals(3, back.height)
        assertContentEquals(img.levels, back.levels)
    }

    @Test
    fun roadSignsFollowV1sTableAndTheOffsetIsClamped() {
        assertEquals(0, RoadSigns.code(TurnSign.Depart))
        assertEquals(3, RoadSigns.code(TurnSign.Left))
        assertEquals(27, RoadSigns.code(TurnSign.RoundaboutCcw))
        assertEquals(34, RoadSigns.code(TurnSign.ForkLeft))
        assertEquals(RoadSigns.MAX_CODE, RoadSigns.code(TurnSign.ForkLeft, offset = 1))
        assertEquals(0, RoadSigns.code(TurnSign.Depart, offset = -1))
        assertEquals(2, RoadSigns.code(TurnSign.Straight, offset = 1))
    }

    @Test
    fun clockwiseSwapsOnlyTheCounterClockwiseVariants() {
        assertEquals(TurnSign.RoundaboutLeftCw, TurnSign.RoundaboutLeftCcw.clockwise())
        assertEquals(TurnSign.UTurnCw, TurnSign.UTurnCcw.clockwise())
        assertEquals(TurnSign.Left, TurnSign.Left.clockwise())
        assertEquals(TurnSign.RoundaboutCw, TurnSign.RoundaboutCw.clockwise())
    }

    @Test
    fun fragmentsCoverTheBmpInOrder() {
        val bmp = ByteArray(10_000) { it.toByte() }
        val parts = MapFragments.split(bmp, session = 7, fragmentBytes = 4096)
        assertEquals(listOf(4096, 4096, 1808), parts.map { it.bytes.size })
        assertEquals(listOf(0, 1, 2), parts.map { it.index })
        assertContentEquals(bmp, parts.fold(ByteArray(0)) { acc, f -> acc + f.bytes })
    }
}
