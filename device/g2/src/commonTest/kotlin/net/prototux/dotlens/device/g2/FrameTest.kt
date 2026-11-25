package net.prototux.nothingeven.device.g2

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.frame.ByteCounter
import net.prototux.nothingeven.device.g2.frame.ProtoPeek
import net.prototux.nothingeven.device.g2.frame.Reassembler
import net.prototux.nothingeven.device.g2.frame.Reassembly
import net.prototux.nothingeven.device.g2.frame.hexToBytes
import net.prototux.nothingeven.device.g2.protocol.DevCfgMessages

class FrameTest {
    private val big = ByteArray(256 * 20) { it.toByte() }

    @Test
    fun multiPacketSplitsAt232AndRoundTrips() {
        // v1 test_multi_packet_roundtrip.
        val frames = AaFrame.encode(0xE0, big, seq = 7)
        assertEquals((big.size + 231) / 232, frames.size)
        assertTrue(frames.all { it.size <= AaFrame.MAX_PACKET_LEN })
        assertEquals(232, frames[0][3].toInt() and 0xFF)
        assertEquals(frames.size, frames[0][4].toInt() and 0xFF)
        assertEquals(1, frames[0][5].toInt())
        assertTrue(frames.all { it[2].toInt() == 7 }, "one seq for all packets")

        val r = Reassembler()
        val out = frames.map { r.feed(it) }
        out.dropLast(1).forEach { assertEquals(Reassembly.Pending, it) }
        val done = assertIs<Reassembly.Complete>(out.last())
        assertContentEquals(big, done.message.payload)
    }

    @Test
    fun emptyPayloadIsOnePacketWithCrc() {
        val f = AaFrame.encode(0x80, ByteArray(0), seq = 0).single()
        assertEquals(AaFrame.HEADER_LEN + AaFrame.CRC_LEN, f.size)
        assertIs<Reassembly.Complete>(Reassembler().feed(f))
    }

    @Test
    fun oversizedPayloadIsRefused() {
        assertFailsWith<IllegalArgumentException> { AaFrame.encode(0xE0, ByteArray(AaFrame.MAX_PAYLOAD + 1), seq = 0) }
    }

    @Test
    fun corruptInputIsReportedNotDropped() {
        val good = AaFrame.encode(0x09, "0802".hexToBytes(), seq = 1).single()
        val badCrc = good.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertIs<Reassembly.Corrupt>(Reassembler().feed(badCrc))
        assertIs<Reassembly.Corrupt>(Reassembler().feed("bb2101".hexToBytes()))
        assertIs<Reassembly.Corrupt>(Reassembler().feed(good.copyOf(good.size - 3)))
    }

    @Test
    fun missingFragmentIsReported() {
        val frames = AaFrame.encode(0xE0, big, seq = 3)
        val r = Reassembler()
        frames.dropLast(1).filterIndexed { i, _ -> i != 1 }.forEach { r.feed(it) }
        val result = r.feed(frames.last())
        val corrupt = assertIs<Reassembly.Corrupt>(result)
        assertTrue("missing packets [2]" in corrupt.reason, corrupt.reason)
    }

    @Test
    fun interleavedMessagesReassembleSeparately() {
        val a = AaFrame.encode(0xE0, big.copyOf(500), seq = 1)
        val b = AaFrame.encode(0x01, big.copyOf(300), seq = 2)
        val r = Reassembler()
        val results = listOf(a[0], b[0], a[1], b[1], a[2]).map { r.feed(it) }
        assertIs<Reassembly.Complete>(results[3])
        assertIs<Reassembly.Complete>(results[4])
    }

    @Test
    fun msgIdNeverReaches256AndWraps() {
        // G2_BLE_PROTOCOL.md §3: msgId >= 256 silently drops the app slot.
        val c = ByteCounter(start = 254)
        val ids = List(600) { c.next() }
        assertTrue(ids.all { it in 0..255 })
        assertEquals(listOf(254, 255, 0, 1), ids.take(4))
    }

    @Test
    fun msgIdsSkipZeroWhenWrapping() {
        // proto3 omits a zero field 2, so a reply to msgId 0 could never be matched.
        val c = ByteCounter(start = 254, min = 1)
        assertEquals(listOf(254, 255, 1, 2), List(4) { c.next() })
    }

    @Test
    fun msgId255EncodesAsOneByteValue() {
        val head = ProtoPeek.head(DevCfgMessages.heartbeat(255))!!
        assertEquals(255, head.msgId)
    }

    @Test
    fun protoPeekKeepsPresenceAndRejectsGarbage() {
        val fields = ProtoPeek.topLevelVarints("0801100022020801".hexToBytes())!!
        assertEquals(mapOf(1 to 1L, 2 to 0L), fields)
        assertNull(ProtoPeek.head("ff".hexToBytes()))
        assertNull(ProtoPeek.head("0a05aa".hexToBytes()), "length beyond the buffer")
        assertContentEquals("0801".hexToBytes(), ProtoPeek.lengthDelimited("0801100022020801".hexToBytes(), 4))
    }
}
