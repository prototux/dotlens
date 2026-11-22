package net.prototux.nothingeven.device.g2.firmware

import g2.ota_transmit.eOTATransmitRsp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.FirmwareImage
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.OtaFailure
import net.prototux.nothingeven.core.device.firmware.OtaProgress
import net.prototux.nothingeven.core.device.firmware.OtaRequest
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.frame.AaMessage
import net.prototux.nothingeven.device.g2.protocol.G2Decoder
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.transport.G2Reply
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class G2OtaPortTest {
    private val image = FirmwareImage("9.9.9.1", ByteArray(OtaWire.CHUNK * 3 + 100) { it.toByte() })

    /** Answers like the placeholder device would; [rsp] picks the code per step and offset. */
    private class Device(val port: G2OtaPort) {
        var rsp: (cid: Int, offset: Long) -> Int = { _, _ -> 0 }
        var resumeAt: Long? = null
        var silent: (cid: Int) -> Boolean = { false }
        var restartNotify = true
        val chunks = mutableListOf<Long>()

        fun answer(s: FakeTransport.Sent): G2Reply {
            val p = s.payload
            if (s.request.sid == OtaWire.DATA_SID) {
                val offset = OtaWire.readU32(p, 0)
                chunks += offset
                val code = rsp(2, offset)
                val next = if (code == 0) offset + p.size - 4 else offset
                if (!silent(2)) reply(byteArrayOf(2, code.toByte()) + u32(next))
                return G2Reply.Written
            }
            val cid = p[0].toInt()
            if (silent(cid)) return G2Reply.Written
            val code = rsp(cid, 0)
            when (cid) {
                0 -> reply(byteArrayOf(0, code.toByte()))
                1 -> reply(byteArrayOf(1, code.toByte()) + u32(resumeAt ?: OtaWire.readU32(p, 9)))
                3 -> {
                    reply(byteArrayOf(3, code.toByte()))
                    if (code == 0 && restartNotify) reply(byteArrayOf(4, eOTATransmitRsp.OTA_RECV_RSP_SYS_RESTART.value.toByte(), 100), notify = true)
                }
            }
            return G2Reply.Written
        }

        fun reply(payload: ByteArray, notify: Boolean = false) {
            val m = AaMessage(AaFrame.TYPE_RSP, 0, OtaWire.CMD_SID, if (notify) AaFrame.FLAG_NOTIFY else 0, payload)
            port.onInbound(Lens.Right, assertIs<Inbound.Binary>(G2Decoder.decode(m)))
        }

        private fun u32(v: Long) = ByteArray(4) { i -> ((v ushr (8 * i)) and 0xFF).toByte() }
    }

    private fun rig(target: FlashTarget = FlashTarget.Simulator): Triple<FakeTransport, G2OtaPort, Device> {
        val transport = FakeTransport()
        val port = G2OtaPort(transport, target, 2.seconds, rebootWait = 5.seconds)
        val device = Device(port)
        transport.respond = device::answer
        return Triple(transport, port, device)
    }

    @Test
    fun onHardwareItRefusesBeforeTheFirstFrame() = runTest {
        val (transport, port) = rig(FlashTarget.Hardware)
        val out = port.install(OtaRequest(image, headerDecoded = true), authorization = null).toList()
        val failed = assertIs<OtaProgress.Failed>(out.single())
        assertEquals(OtaFailure.Refused, failed.failure)
        assertTrue("disabled in this build" in failed.detail && "placeholder" in failed.detail, failed.detail)
        assertEquals(emptyList(), transport.sent)
    }

    @Test
    fun aFullRunSendsStartInformationEveryChunkAndTheCheck() = runTest {
        val (transport, port, device) = rig()
        val out = port.install(OtaRequest(image, headerDecoded = false), null).toList()
        assertEquals(OtaProgress.Done("9.9.9.1"), out.last())
        assertEquals(listOf(0L, 1024L, 2048L, 3072L), device.chunks)
        assertEquals(OtaProgress.Transferring(image.bytes.size.toLong(), image.bytes.size.toLong()), out.filterIsInstance<OtaProgress.Transferring>().last())
        val info = transport.sent[1].payload
        assertEquals(image.bytes.size.toLong(), OtaWire.readU32(info, 1))
        assertEquals(OtaCrc.crc32(image.bytes), OtaWire.readU32(info, 5))
        assertEquals(OtaCrc.crc32(image.bytes), OtaWire.readU32(transport.sent.last().payload, 1))
    }

    @Test
    fun aCrcErrorResendsTheChunkAndThreeEndTheRun() = runTest {
        val (_, port, device) = rig()
        var errors = 1
        device.rsp = { cid, offset -> if (cid == 2 && offset == 1024L && errors-- > 0) CRC else 0 }
        assertIs<OtaProgress.Done>(port.install(OtaRequest(image, false), null).toList().last())
        assertEquals(listOf(0L, 1024L, 1024L, 2048L, 3072L), device.chunks)

        device.chunks.clear()
        device.rsp = { cid, offset -> if (cid == 2 && offset == 2048L) CRC else 0 }
        val failed = assertIs<OtaProgress.Failed>(port.install(OtaRequest(image, false), null).toList().last())
        assertEquals(OtaFailure.CrcMismatch, failed.failure)
        assertEquals(2048L, failed.resumeAt)
        assertEquals(G2OtaPort.CHUNK_ATTEMPTS, device.chunks.count { it == 2048L })
    }

    @Test
    fun everyDeviceCodeEndsTheRunWithItsFailure() = runTest {
        val cases = mapOf(
            eOTATransmitRsp.OTA_RECV_RSP_HEADER_ERR to OtaFailure.HeaderRejected,
            eOTATransmitRsp.OTA_RECV_RSP_PATH_ERR to OtaFailure.PathRejected,
            eOTATransmitRsp.OTA_RECV_RSP_TIMEOUT to OtaFailure.DeviceTimeout,
            eOTATransmitRsp.OTA_RECV_RSP_NO_RESOURCES to OtaFailure.NoResources,
            eOTATransmitRsp.OTA_RECV_RSP_FLASH_WRITE_ERR to OtaFailure.FlashWriteError,
            eOTATransmitRsp.OTA_RECV_RSP_CHECK_FAIL to OtaFailure.CheckFailed,
            eOTATransmitRsp.OTA_RECV_RSP_UPDATING to OtaFailure.AlreadyUpdating,
            eOTATransmitRsp.OTA_RECV_RSP_SYS_RESTART to OtaFailure.DeviceRestarted,
            eOTATransmitRsp.OTA_RECV_RSP_FAIL to OtaFailure.DeviceFailed,
        )
        for ((code, failure) in cases) {
            val (_, port, device) = rig()
            device.rsp = { cid, offset -> if (cid == 2 && offset == 1024L) code.value else 0 }
            val failed = assertIs<OtaProgress.Failed>(port.install(OtaRequest(image, false), null).toList().last(), "$code")
            assertEquals(failure, failed.failure, "$code")
            assertEquals(if (failure.resumable) 1024L else null, failed.resumeAt, "$code")
        }
        // A code the proto does not list breaks the protocol.
        val (_, port, device) = rig()
        device.rsp = { cid, _ -> if (cid == 0) 77 else 0 }
        assertEquals(OtaFailure.Protocol, assertIs<OtaProgress.Failed>(port.install(OtaRequest(image, false), null).toList().last()).failure)
    }

    @Test
    fun aRestartNotifyDuringTheTransferEndsTheRun() = runTest {
        val (_, port, device) = rig()
        device.silent = { it == 2 }
        val run = async { port.install(OtaRequest(image, false), null).toList() }
        runCurrent()
        device.reply(byteArrayOf(4, eOTATransmitRsp.OTA_RECV_RSP_SYS_RESTART.value.toByte(), 0), notify = true)
        val failed = assertIs<OtaProgress.Failed>(run.await().last())
        assertEquals(OtaFailure.DeviceRestarted, failed.failure)
        assertEquals(0L, failed.resumeAt)
    }

    @Test
    fun resumeStartsWhereTheDeviceSaysItStands() = runTest {
        val (_, port, device) = rig()
        device.resumeAt = 1024L
        assertIs<OtaProgress.Done>(port.install(OtaRequest(image, false, resumeFrom = 2048L), null).toList().last())
        assertEquals(listOf(1024L, 2048L, 3072L), device.chunks)

        device.chunks.clear()
        device.resumeAt = 3072L
        val failed = assertIs<OtaProgress.Failed>(port.install(OtaRequest(image, false, resumeFrom = 1024L), null).toList().last())
        assertEquals(OtaFailure.Protocol, failed.failure)
        assertEquals(emptyList(), device.chunks)
    }

    @Test
    fun silenceAndLinkLossAreResumable() = runTest {
        val (transport, port, device) = rig()
        device.silent = { it == 3 }
        val noReply = assertIs<OtaProgress.Failed>(port.install(OtaRequest(image, false), null).toList().last())
        assertEquals(OtaFailure.NoReply, noReply.failure)
        assertEquals(image.bytes.size.toLong(), noReply.resumeAt)

        transport.respond = { s -> if (s.request.sid == OtaWire.DATA_SID) G2Reply.Failed(PortResult.NotConnected) else device.answer(s) }
        val lost = assertIs<OtaProgress.Failed>(port.install(OtaRequest(image, false), null).toList().last())
        assertEquals(OtaFailure.LinkLost, lost.failure)
        assertEquals(0L, lost.resumeAt)
    }

    @Test
    fun aMissingRestartNotifyStillCompletesAfterAPassedCheck() = runTest {
        val (_, port, device) = rig()
        device.restartNotify = false
        assertIs<OtaProgress.Done>(port.install(OtaRequest(image, false), null).toList().last())
    }

    @Test
    fun oneRunAtATime() = runTest {
        val (_, port, device) = rig()
        device.silent = { it == 0 }
        val started = CompletableDeferred<Unit>()
        // Holds the port: the device never answers START.
        val first = launch { port.install(OtaRequest(image, false), null).collect { started.complete(Unit) } }
        started.await()
        val second = assertIs<OtaProgress.Failed>(port.install(OtaRequest(image, false), null).toList().single())
        assertEquals(OtaFailure.Busy, second.failure)
        first.cancel()
    }

    @Test
    fun framesFromTheLeftLensOrOtherServicesAreIgnored() = runTest {
        val (_, port, device) = rig()
        device.silent = { it == 0 }
        val run = async { port.install(OtaRequest(image, false), null).toList() }
        runCurrent()
        val start = AaMessage(AaFrame.TYPE_RSP, 0, OtaWire.CMD_SID, 0, byteArrayOf(0, 0))
        port.onInbound(Lens.Left, assertIs<Inbound.Binary>(G2Decoder.decode(start)))
        val failed = assertIs<OtaProgress.Failed>(run.await().last())
        assertEquals(OtaFailure.NoReply, failed.failure)
    }

    private companion object {
        val CRC = eOTATransmitRsp.OTA_RECV_RSP_CRC_ERR.value
    }
}
