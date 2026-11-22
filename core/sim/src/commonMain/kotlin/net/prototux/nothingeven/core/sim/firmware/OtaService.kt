package net.prototux.nothingeven.core.sim.firmware

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.sim.AaMessage
import net.prototux.nothingeven.core.sim.DropReason
import net.prototux.nothingeven.core.sim.G2Firmware
import net.prototux.nothingeven.core.sim.G2Svc
import net.prototux.nothingeven.core.sim.Reply
import net.prototux.nothingeven.core.sim.SimEnv
import net.prototux.nothingeven.core.sim.SimRecord
import net.prototux.nothingeven.device.g2.firmware.SimOtaImage
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

enum class OtaSimPhase { Idle, Started, Receiving, Verified, Applying, Rebooting }

/** What the simulated OTA service holds: the session, the bytes received and every version it installed. */
data class OtaView(
    val phase: OtaSimPhase = OtaSimPhase.Idle,
    val size: Long = 0,
    val received: Long = 0,
    val sessions: Int = 0,
    val chunks: Int = 0,
    val installed: List<String> = emptyList(),
    val problems: List<String> = emptyList(),
)

/** A step the test can script an answer for ([OtaSim.answer], [OtaSim.mute]). */
enum class OtaSimStep { Start, Information, Chunk, ResultCheck }

/**
 * The G2 OTA service on SIDs 192/193 as the sim models it, in the PLACEHOLDER layout of `:device:g2` `OtaWire`
 * (decoded here by hand, like every sim service). Nothing of it comes from a capture: it exists so the whole flow
 * (accept, chunk acks, every `eOTATransmitRsp` failure, resume, restart) runs end to end before capture C16.
 *
 * Its own rules: right lens only, after auth; HEADER_ERR when the first chunk is not a `SimOtaImage`; NO_RESOURCES
 * above [capacity]; CHECK_FAIL when the image or its CRC is wrong; UPDATING to a START while an image is applied.
 * After a passed check it notifies UPDATING, then SYS_RESTART, restarts both lenses ([reboot]) and reports the new
 * version per lens. A partial image survives a link loss but not a restart.
 */
internal class OtaService(private val fw: G2Firmware, private val env: SimEnv) {
    val view = MutableStateFlow(OtaView())

    /** Sends an unsolicited `c0-01` frame from the right lens; wired by the glasses sim. */
    var push: (ByteArray) -> Boolean = { false }

    /** Drops both lenses and keeps them unreachable for the given time; wired by the glasses sim. */
    var reboot: (Duration) -> Unit = {}

    var capacity: Long = DEFAULT_CAPACITY
    var restartAt: Long? = null

    private class Script(val step: OtaSimStep, val rsp: Int?, var times: Int, val fromOffset: Long)

    private val scripts = mutableListOf<Script>()
    private var buffer: ByteArray? = null
    private var crc = 0L

    fun script(step: OtaSimStep, rsp: Int?, times: Int, fromOffset: Long) {
        scripts += Script(step, rsp, times, fromOffset)
    }

    fun handle(lens: Lens, peer: BdAddr, msg: AaMessage): List<Reply> {
        val cid = if (G2Svc.sid(msg.service) == CMD_SID) msg.payload.firstOrNull()?.toInt()?.and(0xFF) else null
        env.record(SimRecord.Received(env.now(), peer, msg.service, cid, null, msg.payload.size))
        if (lens == Lens.Left) return fw.drop(peer, msg.service, DropReason.LeftLensIgnores)
        if (fw.config.requireAuth && lens !in fw.view.value.authenticated) return fw.drop(peer, msg.service, DropReason.NotAuthenticated)
        if (G2Svc.sid(msg.service) == DATA_SID) return chunk(msg.payload)
        return when (cid) {
            CID_START -> start()
            CID_INFORMATION -> information(msg.payload)
            CID_RESULT_CHECK -> resultCheck(msg.payload)
            else -> emptyList<Reply>().also { problem("OTA command $cid not modelled") }
        }
    }

    fun linkLost() {
        if (view.value.phase == OtaSimPhase.Started) update { it.copy(phase = OtaSimPhase.Idle) }
    }

    private fun start(): List<Reply> {
        scripted(OtaSimStep.Start, 0)?.let { return answer(CID_START, it) }
        val phase = view.value.phase
        if (phase == OtaSimPhase.Applying || phase == OtaSimPhase.Verified) return answer(CID_START, listOf(RSP_UPDATING))
        update { it.copy(phase = OtaSimPhase.Started, sessions = it.sessions + 1) }
        return answer(CID_START, listOf(RSP_SUCCESS))
    }

    private fun information(p: ByteArray): List<Reply> {
        if (p.size < INFO_LEN) return answer(CID_INFORMATION, listOf(RSP_FAIL), 0)
        val size = u32(p, 1)
        val imageCrc = u32(p, 5)
        val offset = u32(p, 9)
        scripted(OtaSimStep.Information, 0)?.let { return answer(CID_INFORMATION, it, 0) }
        if (view.value.phase != OtaSimPhase.Started) {
            problem("INFORMATION outside a session")
            return answer(CID_INFORMATION, listOf(RSP_FAIL), 0)
        }
        if (size > capacity) return answer(CID_INFORMATION, listOf(RSP_NO_RESOURCES), 0)
        val sameImage = buffer?.size?.toLong() == size && crc == imageCrc
        val accepted = if (sameImage) minOf(offset, view.value.received) else 0L
        if (!sameImage) {
            buffer = ByteArray(size.toInt())
            crc = imageCrc
        }
        update { it.copy(phase = OtaSimPhase.Receiving, size = size, received = accepted) }
        return answer(CID_INFORMATION, listOf(RSP_SUCCESS), accepted)
    }

    private fun chunk(p: ByteArray): List<Reply> {
        if (p.size < 4) return answer(CID_FILE, listOf(RSP_FAIL), view.value.received)
        val offset = u32(p, 0)
        val data = p.copyOfRange(4, p.size)
        restartAt?.let { at -> if (offset >= at) return restart() }
        scripted(OtaSimStep.Chunk, offset)?.let { return answer(CID_FILE, it, offset) }
        val v = view.value
        val image = buffer
        if (v.phase != OtaSimPhase.Receiving || image == null || offset != v.received || offset + data.size > image.size) {
            problem("chunk at $offset does not continue the image (received ${v.received} of ${v.size})")
            return answer(CID_FILE, listOf(RSP_FAIL), v.received)
        }
        if (offset == 0L && !looksLikeSimImage(data)) return answer(CID_FILE, listOf(RSP_HEADER_ERR), 0)
        data.copyInto(image, offset.toInt())
        val received = offset + data.size
        update { it.copy(received = received, chunks = it.chunks + 1) }
        return answer(CID_FILE, listOf(RSP_SUCCESS), received)
    }

    private fun resultCheck(p: ByteArray): List<Reply> {
        scripted(OtaSimStep.ResultCheck, 0)?.let { return answer(CID_RESULT_CHECK, it) }
        val v = view.value
        val image = buffer
        val header = image?.let(SimOtaImage::parse)
        val ok = p.size >= 5 && v.phase == OtaSimPhase.Receiving && image != null && v.received == v.size &&
            SimCrc.crc32(image) == crc && u32(p, 1) == crc && header != null
        if (!ok || header == null) {
            problem("result check failed")
            return answer(CID_RESULT_CHECK, listOf(RSP_CHECK_FAIL))
        }
        update { it.copy(phase = OtaSimPhase.Verified) }
        apply(header.version)
        return answer(CID_RESULT_CHECK, listOf(RSP_SUCCESS))
    }

    /** Applies the verified image, then restarts both lenses into [version]. Timings are ours. */
    private fun apply(version: String) {
        env.after(APPLY_TIME) {
            update { it.copy(phase = OtaSimPhase.Applying) }
            push(notify(RSP_UPDATING, 100))
            env.after(RESTART_NOTICE) {
                push(notify(RSP_SYS_RESTART, 100))
                env.after(DROP_DELAY) {
                    fw.firmwareLeft = version
                    fw.firmwareRight = version
                    buffer = null
                    update { it.copy(phase = OtaSimPhase.Rebooting, received = 0, installed = it.installed + version) }
                    restartLenses()
                }
            }
        }
    }

    /** The scripted mid-transfer restart: the partial image is lost. */
    private fun restart(): List<Reply> {
        restartAt = null
        val v = view.value
        push(notify(RSP_SYS_RESTART, if (v.size > 0) (v.received * 100 / v.size).toInt() else 0))
        buffer = null
        update { it.copy(phase = OtaSimPhase.Rebooting, received = 0) }
        env.after(DROP_DELAY) { restartLenses() }
        return emptyList()
    }

    private fun restartLenses() {
        fw.note(null, "OTA: restarting both lenses for $DOWNTIME")
        reboot(DOWNTIME)
        env.after(DOWNTIME) { update { it.copy(phase = OtaSimPhase.Idle) } }
    }

    /** Null when no script applies; an empty list for a muted step. */
    private fun scripted(step: OtaSimStep, offset: Long): List<Int>? {
        val s = scripts.firstOrNull { it.step == step && it.times > 0 && offset >= it.fromOffset } ?: return null
        s.times--
        return listOfNotNull(s.rsp)
    }

    /** No answer for an empty [rsp] (a muted step). */
    private fun answer(cid: Int, rsp: List<Int>, value: Long? = null): List<Reply> = rsp.map { code ->
        val body = byteArrayOf(cid.toByte(), code.toByte()) + (value?.let(::u32bytes) ?: ByteArray(0))
        Reply(G2Svc.reply(CMD_SID), body, fw.timings.nativeAck)
    }

    private fun notify(rsp: Int, percent: Int) = byteArrayOf(CID_NOTIFY.toByte(), rsp.toByte(), percent.toByte())

    private fun looksLikeSimImage(first: ByteArray): Boolean =
        first.size > SimOtaImage.MAGIC.size && first.copyOfRange(0, SimOtaImage.MAGIC.size).contentEquals(SimOtaImage.MAGIC) &&
            first[SimOtaImage.MAGIC.size].toInt() == SimOtaImage.LAYOUT

    private fun problem(text: String) {
        fw.note(null, "OTA: $text")
        update { it.copy(problems = it.problems + text) }
    }

    private fun update(change: (OtaView) -> OtaView) = view.update(change)

    private fun u32(b: ByteArray, at: Int): Long = (0..3).fold(0L) { acc, i -> acc or ((b[at + i].toLong() and 0xFF) shl (8 * i)) }

    private fun u32bytes(v: Long) = ByteArray(4) { i -> ((v ushr (8 * i)) and 0xFF).toByte() }

    companion object {
        const val CMD_SID = 0xC0
        const val DATA_SID = 0xC1

        // eOTATransmitCID / eOTATransmitRsp (ota_transmit.proto), restated so the sim does not share the driver's code.
        const val CID_START = 0
        const val CID_INFORMATION = 1
        const val CID_FILE = 2
        const val CID_RESULT_CHECK = 3
        const val CID_NOTIFY = 4
        const val RSP_SUCCESS = 0
        const val RSP_HEADER_ERR = 1
        const val RSP_NO_RESOURCES = 5
        const val RSP_CHECK_FAIL = 7
        const val RSP_UPDATING = 8
        const val RSP_SYS_RESTART = 9
        const val RSP_FAIL = 10

        private const val INFO_LEN = 13

        /** Ours: room for an image on the glasses. Unknown on hardware. */
        const val DEFAULT_CAPACITY = 32L * 1024 * 1024

        val APPLY_TIME: Duration = 2.seconds
        val RESTART_NOTICE: Duration = 1.seconds
        val DROP_DELAY: Duration = 200.milliseconds
        val DOWNTIME: Duration = 8.seconds

        fun claims(service: Int): Boolean = G2Svc.sid(service) == CMD_SID || G2Svc.sid(service) == DATA_SID
    }
}

/** CRC-32 (IEEE 802.3), the sim's own copy. */
internal object SimCrc {
    private val TABLE = LongArray(256) { n ->
        var c = n.toLong()
        repeat(8) { c = if (c and 1L != 0L) 0xEDB88320L xor (c ushr 1) else c ushr 1 }
        c
    }

    fun crc32(data: ByteArray): Long {
        var crc = 0xFFFFFFFFL
        for (b in data) crc = TABLE[((crc xor b.toLong()) and 0xFF).toInt()] xor (crc ushr 8)
        return crc xor 0xFFFFFFFFL
    }
}
