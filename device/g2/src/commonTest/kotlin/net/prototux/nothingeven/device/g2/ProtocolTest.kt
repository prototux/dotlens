package net.prototux.nothingeven.device.g2

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.device.g2.protocol.DevCfgMessages
import net.prototux.nothingeven.device.g2.frame.toHex
import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.frame.AaMessage
import net.prototux.nothingeven.device.g2.frame.hexToBytes
import net.prototux.nothingeven.device.g2.protocol.CivilTime
import net.prototux.nothingeven.device.g2.protocol.DeviceInfoReply
import net.prototux.nothingeven.device.g2.protocol.G2Decoder
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.protocol.NotificationJson
import net.prototux.nothingeven.device.g2.protocol.ReplyCheck
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.protocol.utf8Prefix
import net.prototux.nothingeven.device.g2.ring.RingAssembler
import net.prototux.nothingeven.device.g2.ring.RingAssembly
import net.prototux.nothingeven.device.g2.ring.RingFragments
import net.prototux.nothingeven.device.g2.ring.RingFrame

class ProtocolTest {
    private fun rx(sid: Int, payload: String, flags: Int = 0) =
        G2Decoder.decode(AaMessage(AaFrame.TYPE_RSP, 0, sid, flags, payload.hexToBytes()))

    @Test
    fun unknownServiceAndCommandGoToTheUnknownLog() {
        assertIs<Inbound.Unknown>(rx(0x42, "0801"))
        val cmd = assertIs<Inbound.Unknown>(rx(ServiceTable.DASHBOARD, "0863100a"))
        assertEquals(99, cmd.command)
        assertEquals(10, cmd.msgId)
        assertIs<Inbound.Unknown>(rx(ServiceTable.DASHBOARD, "ffff"), "not protobuf")
    }

    @Test
    fun binaryServicesAndErrorFlagsAreClassified() {
        assertIs<Inbound.Binary>(rx(ServiceTable.FILE_CMD, "0000"))
        val rejected = assertIs<Inbound.Rejected>(rx(ServiceTable.G2_SETTING, "08041007", flags = 0x06))
        assertEquals(7, rejected.msgId)
        assertNotNull(ReplyCheck.error(rejected))
    }

    @Test
    fun fileAckStatusIsChecked() {
        assertNull(ReplyCheck.error(rx(ServiceTable.FILE_CMD, "0000")))
        assertEquals(2, ReplyCheck.error(rx(ServiceTable.FILE_DATA, "0102"))?.code)
    }

    @Test
    fun deviceInfoKeepsAbsentFieldsUnknown() {
        val info = assertNotNull(DeviceInfoReply.parse("0802100522020801".hexToBytes()))
        assertNull(info.battery, "a request echo carries no battery, which must not read as 0 %")
        val full = assertNotNull(
            DeviceInfoReply.parse(
                "0802100222230801102318062a08322e302e372e31363208322e302e372e3136401e50016064900101".hexToBytes(),
            ),
        )
        assertEquals(100, full.battery)
        assertEquals("2.0.7.16", full.firmwareRight)
        assertEquals(30, full.headUpAngle)
        assertEquals(true, full.wearDetection)
        assertNull(full.charging)
    }

    @Test
    fun civilTime() {
        val t = Instant.fromEpochSeconds(1_700_000_000)
        val utc = CivilTime.of(t, 0.hours)
        assertEquals("20231114T221320", utc.compact())
        assertEquals("Tue", utc.weekdayShort())
        assertEquals("17:13", CivilTime.of(t, (-5).hours).hhmm())
        assertEquals("20240229T000000", CivilTime.of(Instant.fromEpochSeconds(1_709_164_800), 0.minutes).compact())
        assertEquals("19691231T235959", CivilTime.of(Instant.fromEpochSeconds(-1), 0.minutes).compact())
        assertEquals("Wed", CivilTime.of(Instant.fromEpochSeconds(-1), 0.minutes).weekdayShort())
    }

    @Test
    fun notificationJsonEscapesAndCaps() {
        val json = NotificationJson.notification(
            NotificationJson.Content(7, "org.x", "X", "say \"hi\"\n", "", "é".repeat(400), 1_700_000_000, "20231114T221320"),
        ).decodeToString()
        assertTrue(json.startsWith("{\"android_notification\":{\"msg_id\":7,\"action\":0,"), json)
        assertTrue("\"title\":\"say \\\"hi\\\"\\n\"" in json, json)
        val message = json.substringAfter("\"message\":\"").substringBefore('"')
        assertEquals(NotificationJson.MESSAGE_MAX - 1, message.encodeToByteArray().size, "511 B cap, whole code points")
    }

    @Test
    fun utf8PrefixNeverSplitsACodePoint() {
        assertEquals("ab", "abc".utf8Prefix(2))
        assertEquals("", "é".utf8Prefix(1))
        assertEquals("😀", "😀😀".utf8Prefix(5))
    }

    @Test
    fun whitelistHasTheAppsAndTheCap() {
        val json = NotificationJson.whitelist(listOf("org.a" to "A")).decodeToString()
        assertTrue("\"list\":[{\"id\":\"org.a\",\"name\":\"A\"}]" in json, json)
        assertFailsWith<IllegalArgumentException> { NotificationJson.whitelist(List(101) { "a$it" to "A" }) }
    }

    @Test
    fun ringCorruptionIsReported() {
        val frame = RingFrame(RingFrame.MODULE_SYSTEM, RingFrame.CMD_DEVICE_INFO, seq = 9).encode()
        val damaged = frame.copyOf().also { it[6] = 0x05 }
        assertFalse(assertIs<RingFrame.Parsed.Frame>(RingFrame.parse(damaged)).crcOk)
        assertIs<RingFrame.Parsed.NotRing>(RingFrame.parse(ByteArray(12)))

        val fragments = RingFragments.split(frame).map { it.copyOf() }
        fragments[0][1] = (fragments[0][1] + 1).toByte()
        val done = assertIs<RingAssembly.Complete>(RingAssembler().feed(fragments[0]))
        assertFalse(done.batchOk, "batch id no longer the CRC-32C of the frame")
    }

    @Test
    fun ringMacGoesOnTheWireLittleEndian() {
        // PROTOCOL_NOTES.md §0x91-00: the ring C2:00:00:C3:F0:B8 (connection table) is carried as b8 f0 c3 00 00 c2.
        val bytes = DevCfgMessages.ringConnectInfo(0x18, BdAddr.of("C2:00:00:C3:F0:B8"))
        assertEquals("080610182a0a08011206b8f0c30000c2", bytes.toHex())
    }
}
