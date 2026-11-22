package net.prototux.nothingeven.device.g2.firmware

import g2.ota_transmit.eOTATransmitCID
import g2.ota_transmit.eOTATransmitRsp
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.OtaFailure
import net.prototux.nothingeven.core.device.firmware.OtaPort
import net.prototux.nothingeven.core.device.firmware.OtaProgress
import net.prototux.nothingeven.core.device.firmware.OtaRequest
import net.prototux.nothingeven.core.device.firmware.OtaStep
import net.prototux.nothingeven.core.device.firmware.RealFlash
import net.prototux.nothingeven.core.device.firmware.RealFlashAuthorization
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.ReplyKey
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [OtaPort] on the G2's OTA service: START -> INFORMATION -> FILE (chunks) -> RESULT_CHECK, then the glasses
 * restart (`REPORT_APP_ANALYSIS.md` §17.2), in the placeholder byte layout of [OtaWire]. Every answer arrives on
 * SID 192 from the right lens; a CRC error on a chunk resends it up to [CHUNK_ATTEMPTS] times, every other
 * failure ends the run with the offset the glasses acknowledged so a later run can resume.
 *
 * On [FlashTarget.Hardware] it refuses before the first frame while [RealFlash.BUILD_ENABLED] or
 * [OtaWire.CONFIRMED_BY_CAPTURE] is false, the header is not decoded, or no unused authorization is given.
 */
class G2OtaPort(
    private val transport: G2Transport,
    override val target: FlashTarget,
    private val timeout: Duration,
    private val log: (String) -> Unit = {},
    private val rebootWait: Duration = REBOOT_WAIT,
) : OtaPort {
    private val frames = Channel<OtaWire.Frame>(INBOUND_BUFFER, BufferOverflow.DROP_OLDEST)
    private val running = Mutex()

    /** Called by the inbound router for every binary frame; only SID 192 from the right lens counts. */
    fun onInbound(lens: Lens, inbound: Inbound.Binary) {
        val m = inbound.message
        if (lens != Lens.Right || m.sid != OtaWire.CMD_SID) return
        val frame = OtaWire.parse(m.payload, m.isNotify) ?: return log("ota: ${m.payload.size} B frame ignored")
        frames.trySend(frame)
    }

    override fun install(request: OtaRequest, authorization: RealFlashAuthorization?): Flow<OtaProgress> = flow {
        refusal(request, authorization)?.let { return@flow emit(it) }
        if (!running.tryLock()) {
            return@flow emit(OtaProgress.Failed(OtaFailure.Busy, "another update is running", request.resumeFrom))
        }
        try {
            Session(request, this).run()
        } finally {
            running.unlock()
        }
    }

    private fun refusal(request: OtaRequest, authorization: RealFlashAuthorization?): OtaProgress.Failed? {
        if (target == FlashTarget.Simulator) return null
        val reasons = buildList {
            if (!RealFlash.BUILD_ENABLED) add("real flashing is disabled in this build")
            if (!OtaWire.CONFIRMED_BY_CAPTURE) add("the OTA byte layout is a placeholder until capture C16")
            if (!request.headerDecoded) add("the image header is not decoded")
            if (authorization == null) add("no confirmation for this run")
        }
        if (reasons.isNotEmpty()) return OtaProgress.Failed(OtaFailure.Refused, reasons.joinToString("; "), null)
        // Consumed only once everything else holds, so a refused run does not use up the user's confirmation.
        return if (authorization?.consume() == true) null else OtaProgress.Failed(OtaFailure.Refused, "this confirmation was already used", null)
    }

    private sealed interface Answer {
        class Ok(val frame: OtaWire.Frame) : Answer

        class Error(val failure: OtaFailure, val detail: String) : Answer
    }

    private inner class Session(private val r: OtaRequest, private val out: FlowCollector<OtaProgress>) {
        private val bytes = r.image.bytes
        private val total = bytes.size.toLong()
        private val crc = OtaCrc.crc32(bytes)
        private var acked = r.resumeFrom

        suspend fun run() {
            while (frames.tryReceive().isSuccess) { /* answers left over from an earlier run */ }
            out.emit(OtaProgress.Step(OtaStep.Start))
            ask(OtaWire.start(), eOTATransmitCID.OTA_TRANSMIT_START) ?: return
            out.emit(OtaProgress.Step(OtaStep.Information))
            val info = ask(OtaWire.information(total, crc, r.resumeFrom), eOTATransmitCID.OTA_TRANSMIT_INFORMATION) ?: return
            val from = info.value ?: 0
            if (from > r.resumeFrom) {
                acked = 0
                return fail(OtaFailure.Protocol, "the glasses would continue at $from, beyond the requested ${r.resumeFrom}")
            }
            acked = from
            out.emit(OtaProgress.Step(OtaStep.Transfer))
            out.emit(OtaProgress.Transferring(acked, total))
            while (acked < total) {
                if (!chunk()) return
                out.emit(OtaProgress.Transferring(acked, total))
            }
            out.emit(OtaProgress.Step(OtaStep.ResultCheck))
            ask(OtaWire.resultCheck(crc), eOTATransmitCID.OTA_TRANSMIT_RESULT_CHECK) ?: return
            out.emit(OtaProgress.Step(OtaStep.Rebooting))
            awaitRestart()
            out.emit(OtaProgress.Done(r.image.version))
        }

        /** Sends the chunk at [acked]; false once the run has failed. */
        private suspend fun chunk(): Boolean {
            val end = minOf(acked + OtaWire.CHUNK, total)
            val data = OtaWire.data(acked, bytes.copyOfRange(acked.toInt(), end.toInt()))
            var last: Answer.Error? = null
            repeat(CHUNK_ATTEMPTS) {
                when (val a = exchange(OtaWire.DATA_SID, data, eOTATransmitCID.OTA_TRANSMIT_FILE)) {
                    is Answer.Ok -> {
                        val next = a.frame.value
                        if (next != end) {
                            fail(OtaFailure.Protocol, "FILE answer continues at $next, expected $end")
                            return false
                        }
                        acked = end
                        return true
                    }
                    is Answer.Error -> {
                        if (a.failure != OtaFailure.CrcMismatch) {
                            fail(a.failure, a.detail)
                            return false
                        }
                        log("ota: CRC error on the chunk at $acked, sending it again")
                        last = a
                    }
                }
            }
            val error = checkNotNull(last)
            fail(error.failure, "${error.detail} ($CHUNK_ATTEMPTS attempts at offset $acked)")
            return false
        }

        /** The answer to [payload] on success; on failure emits [OtaProgress.Failed] and returns null. */
        private suspend fun ask(payload: ByteArray, expect: eOTATransmitCID): OtaWire.Frame? =
            when (val a = exchange(OtaWire.CMD_SID, payload, expect)) {
                is Answer.Ok -> a.frame
                is Answer.Error -> null.also { fail(a.failure, a.detail) }
            }

        private suspend fun exchange(sid: Int, payload: ByteArray, expect: eOTATransmitCID): Answer {
            val sent = transport.send(G2Request(sid, reply = ReplyKey.None, timeout = timeout, build = { payload }))
            when (sent) {
                G2Reply.Written, is G2Reply.Replied -> {}
                G2Reply.TimedOut -> return Answer.Error(OtaFailure.NoReply, "${expect.name} was not written within $timeout")
                is G2Reply.Failed -> return Answer.Error(
                    OtaFailure.LinkLost,
                    if (sent.result == PortResult.NotConnected) "the glasses disconnected" else "write failed: ${sent.result}",
                )
            }
            val frame = withTimeoutOrNull(timeout) { next(expect) }
                ?: return Answer.Error(OtaFailure.NoReply, "no ${expect.name} answer within $timeout")
            val failure = OtaCodes.failure(frame.rsp) ?: return Answer.Ok(frame)
            return Answer.Error(failure, "${expect.name}: ${OtaCodes.name(frame)}${if (frame.notify) " (notify)" else ""}")
        }

        /** The answer to [expect], or a notify that ends the transfer on the glasses' side. */
        private suspend fun next(expect: eOTATransmitCID): OtaWire.Frame {
            while (true) {
                val f = frames.receive()
                if (!f.notify && f.cid == expect) return f
                if (f.notify && f.rsp != eOTATransmitRsp.OTA_RECV_RSP_UPDATING && OtaCodes.failure(f.rsp) != null) return f
                log("ota: $f ignored while waiting for ${expect.name}")
            }
        }

        /** The check passed; the restart notify only confirms what is already settled, so its absence is logged. */
        private suspend fun awaitRestart() {
            val restart = withTimeoutOrNull(rebootWait) { restartNotify() }
            if (restart == null) log("ota: no restart notify within $rebootWait after a passed check")
        }

        private suspend fun restartNotify(): OtaWire.Frame {
            while (true) {
                val f = frames.receive()
                if (f.notify && f.rsp == eOTATransmitRsp.OTA_RECV_RSP_SYS_RESTART) return f
            }
        }

        private suspend fun fail(failure: OtaFailure, detail: String) {
            out.emit(OtaProgress.Failed(failure, detail, if (failure.resumable) acked else null))
        }
    }

    companion object {
        /** Sends of one chunk on CRC errors. Ours (v1's transmitter used 3). */
        const val CHUNK_ATTEMPTS = 3

        /** Ours: how long the glasses may take to apply and restart. Unverified. */
        val REBOOT_WAIT: Duration = 60.seconds

        private const val INBOUND_BUFFER = 64
    }
}
