package net.prototux.nothingeven.device.g2

import g2.dev_pair_manager.eGlassesLR
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.frame.AaMessage
import net.prototux.nothingeven.device.g2.frame.Crc
import net.prototux.nothingeven.device.g2.frame.ProtoPeek
import net.prototux.nothingeven.device.g2.frame.Reassembler
import net.prototux.nothingeven.device.g2.frame.Reassembly
import net.prototux.nothingeven.device.g2.frame.hexToBytes
import net.prototux.nothingeven.device.g2.frame.toHex
import net.prototux.nothingeven.device.g2.protocol.DashboardMessages
import net.prototux.nothingeven.device.g2.protocol.DevCfgMessages
import net.prototux.nothingeven.device.g2.protocol.FileService
import net.prototux.nothingeven.device.g2.protocol.G2Decoder
import net.prototux.nothingeven.device.g2.protocol.HubMessages
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.protocol.SettingMessages
import net.prototux.nothingeven.device.g2.protocol.SystemMessages
import net.prototux.nothingeven.device.g2.ring.RingAssembler
import net.prototux.nothingeven.device.g2.ring.RingAssembly
import net.prototux.nothingeven.device.g2.ring.RingFragments
import net.prototux.nothingeven.device.g2.ring.RingFrame

/** Every golden vector, byte for byte (PLAN §6). Vectors come from the JSON files in `testdata/vectors/`. */
class GoldenVectorTest {
    /** Our encoder for each vector that has one; keyed by vector name (aa and payload vectors share names). */
    private val builders: Map<String, () -> ByteArray> = mapOf(
        "dev_config.auth" to { DevCfgMessages.auth(0x0C) },
        "dev_config.pipe_role.left" to { DevCfgMessages.pipeRole(0x0E, eGlassesLR.LEFT) },
        "dev_config.pipe_role.right" to { DevCfgMessages.pipeRole(0x0E) },
        "dev_config.time_sync" to { DevCfgMessages.timeSync(0x0F, 1_700_000_000, -24) },
        "dev_config.heartbeat" to { DevCfgMessages.heartbeat(0x10) },
        "g2_setting.head_up_off" to { SettingMessages.headUpSwitch(1, enabled = false) },
        "g2_setting.head_up_angle" to { SettingMessages.headUpAngle(1, angle = 30) },
        "g2_setting.hud_height" to { SettingMessages.hudHeight(1, 99) },
        "g2_setting.basic_info_request" to { SettingMessages.basicInfoRequest(5) },
        "onboarding.finish" to { SystemMessages.onboardingFinish(7) },
        "sync_info.request" to { SystemMessages.syncInfoRequest(9) },
        "evenhub.keepalive" to { HubMessages.keepalive(0x4F) },
        "dashboard.clear_all" to { DashboardMessages.clearAll(0x4A) },
        "dashboard.schedule_clear" to { DashboardMessages.scheduleClear(0x4B) },
        "dashboard.app_receive" to { DashboardMessages.appReceive(0x50, 1) },
    )

    private fun kind(k: String) = GoldenVectors.all.filter { it.kind == k }.also { assertTrue(it.isNotEmpty(), "no $k vectors") }

    @Test
    fun allVectorsAreEmbedded() {
        assertEquals(GoldenVectors.COUNT, GoldenVectors.all.size)
        assertEquals(GoldenVectors.all.size, GoldenVectors.all.map { "${it.file}:${it.name}" }.toSet().size, "duplicate names")
    }

    @Test
    fun checksums() {
        for (v in kind("crc")) {
            val data = v.hex.hexToBytes()
            val actual = when (v.extra["algorithm"]) {
                "crc16_ccitt" -> Crc.crc16Ccitt(data).toLong()
                "crc16_modbus" -> Crc.crc16Modbus(data).toLong()
                "crc32c" -> Crc.crc32c(data)
                "crc32c_msb" -> Crc.crc32cMsb(data)
                else -> error("unknown algorithm in $v")
            }
            assertEquals(v.extra.getValue("value").toLong(), actual, v.toString())
        }
    }

    @Test
    fun negativeVarintUsesTwosComplement() {
        val v = kind("varint").single()
        val encoded = PbWriter().varint(1, v.extra.getValue("value").toLong()).encode()
        assertEquals("08" + v.hex, encoded.toHex())
    }

    @Test
    fun aaFramesReassemble() {
        for (v in kind("aa")) {
            val r = Reassembler().feed(v.hex.hexToBytes())
            assertIs<Reassembly.Complete>(r, v.toString())
            val m = r.message
            assertEquals(v.type, m.type, v.toString())
            assertEquals(v.seq, m.seq, v.toString())
            assertEquals(v.sid, m.sid, v.toString())
            assertEquals(v.flags, m.flags, v.toString())
            assertEquals(v.payload, m.payload.toHex(), v.toString())
            val inbound = G2Decoder.decode(m)
            // Doc examples that disagree with the corrected schema (weather and stock as double; the firmware
            // wants float) must be refused.
            if (v.schemaMismatch) {
                assertIs<Inbound.Unknown>(inbound, v.toString())
            } else {
                assertIs<Inbound.Decoded>(inbound, v.toString())
            }
        }
    }

    @Test
    fun aaFramesEncodeByteForByte() {
        for (v in kind("aa").filter { it.reencode == "exact" }) {
            val frame = AaFrame.encode(v.sid!!, builders.getValue(v.name)(), v.seq!!, v.flags!!, v.type!!)
            assertEquals(v.hex, frame.single().toHex(), v.toString())
        }
    }

    @Test
    fun payloadsCarryCommandAndMsgId() {
        for (v in kind("payload")) {
            val head = assertNotNull(ProtoPeek.head(v.hex.hexToBytes()), v.toString())
            assertEquals(v.command, head.command ?: 0, v.toString())
            assertEquals(v.msgId, head.msgId, v.toString())
        }
    }

    @Test
    fun payloadsDecodeWithTheSchema() {
        for (v in kind("payload")) {
            val inbound = G2Decoder.decode(AaMessage(AaFrame.TYPE_CMD, 0, v.sid!!, AaFrame.FLAG_REQUEST, v.hex.hexToBytes()))
            if (v.schemaMismatch) {
                // The bytes disagree with a wire type in proto/g2, so Wire must refuse them (an unknown frame).
                assertIs<Inbound.Unknown>(inbound, v.toString())
            } else {
                val decoded = assertIs<Inbound.Decoded>(inbound, v.toString())
                assertEquals(v.command, decoded.command.value, v.toString())
            }
        }
    }

    @Test
    fun buildersReproduceExactPayloads() {
        for (v in kind("payload").filter { it.reencode == "exact" }) {
            assertEquals(v.hex, builders.getValue(v.name)().toHex(), v.toString())
        }
    }

    @Test
    fun buildersMatchSemanticVectors() {
        for (v in GoldenVectors.all.filter { it.reencode == "semantic" }) {
            val adapter = assertNotNull(ServiceTable[v.sid!!]?.schema, v.toString()).adapter
            val theirs = (v.payload ?: v.hex).hexToBytes()
            assertEquals(adapter.decode(theirs), adapter.decode(builders.getValue(v.name)()), v.toString())
        }
    }

    @Test
    fun everyEncodableVectorHasABuilder() {
        val missing = GoldenVectors.all.filter { it.reencode == "exact" || it.reencode == "semantic" }
            .filter { it.kind == "aa" || it.kind == "payload" }
            .filter { it.name !in builders }
        assertTrue(missing.isEmpty(), "vectors without a builder: $missing")
    }

    /**
     * The official app's captured ring requests, rebuilt byte for byte: fragment header with the CRC-32C (MSB)
     * batch id, system command 0 with the function as sub, the CCITT compact inner checksum (hardware test 1:
     * pairAuth was never answered with v1's framing).
     */
    @Test
    fun ringRequestsMatchTheOfficialApp() {
        val vectors = kind("ring_request")
        assertEquals(5, vectors.size)
        for (v in vectors) {
            val request = RingFrame(
                module = v.extra.getValue("module").toInt(),
                command = v.command!!,
                sub = v.extra.getValue("sub").toInt(),
                status = v.extra.getValue("status").toInt(),
                seq = v.seq!!,
                data = v.extra.getValue("data").hexToBytes(),
            )
            val fragments = RingFragments.split(request.encode())
            assertEquals(listOf(v.hex), fragments.map { it.toHex() }, v.name)
            val done = assertIs<RingAssembly.Complete>(RingAssembler().feed(v.hex.hexToBytes()), v.name)
            assertTrue(done.batchOk, v.name)
            assertTrue(RingFrame.requestChecksumOk(done.frame), v.name)
        }
        assertEquals(kind("ring_request").first { it.name == "ring.pair_auth" }.hex, RingFragments.split(RingFrame.pairAuth(1).encode()).single().toHex())
    }

    @Test
    fun ringAnswersUseModbusAndSplitIntoDescendingFragments() {
        val frame = RingFrame.system(RingFrame.SUB_DEVICE_INFO, seq = 0x1234, data = ByteArray(32) { it.toByte() }).encodeFromRing()
        val parsed = assertIs<RingFrame.Parsed.Frame>(RingFrame.parse(frame))
        assertTrue(parsed.crcOk)
        val fragments = RingFragments.split(frame, chunk = 20)
        assertEquals(listOf(2, 1, 0), fragments.map { it[0].toInt() })
        val assembler = RingAssembler()
        val results = fragments.map { assembler.feed(it) }
        results.dropLast(1).forEach { assertEquals(RingAssembly.Pending, it) }
        val done = assertIs<RingAssembly.Complete>(results.last())
        assertContentEquals(frame, done.frame)
        assertTrue(done.batchOk)
    }

    @Test
    fun fileStart() {
        val v = kind("file_start").single()
        val start = FileService.start(
            v.extra.getValue("file_type").toInt(),
            v.extra.getValue("content").hexToBytes(),
            v.extra.getValue("file_name"),
        )
        assertEquals(v.hex, start.toHex())
        assertEquals(FileService.START_LEN, start.size)
    }
}
