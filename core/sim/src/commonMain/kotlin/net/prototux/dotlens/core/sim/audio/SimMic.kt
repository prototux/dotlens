package net.prototux.nothingeven.core.sim.audio

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.core.sim.DropReason
import net.prototux.nothingeven.core.sim.G2LensSim
import net.prototux.nothingeven.core.sim.G2Svc
import net.prototux.nothingeven.core.sim.GlassesView
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.Reply
import net.prototux.nothingeven.core.sim.Request
import net.prototux.nothingeven.core.sim.SimEnv
import net.prototux.nothingeven.core.sim.SimRecord
import net.prototux.nothingeven.core.sim.int
import net.prototux.nothingeven.core.sim.message
import net.prototux.nothingeven.device.g2.protocol.G2Gatt as DriverGatt

/**
 * The G2 microphone (evenapp v1 `docs/PROTOCOL_V2.md` §6, `docs/AUDIO.md`): EvenHub cmd 15 `{18:{1:1|0}}` switches
 * it while a Hub page is up; while on, both lenses push the same packet of five 40-byte LC3 frames on `…6402`
 * every 50 ms, raw (not AA-framed). The mic dies with the page. Packet contents are synthetic (not decodable LC3
 * unless [packet] is replaced) and differ from one packet to the next, as a live mic's do.
 *
 * Wired by the firmware: [handle] for EvenHub cmd 15, [attach] once the lenses exist.
 */
class SimMic internal constructor(
    private val env: SimEnv,
    private val view: StateFlow<GlassesView>,
    private val ackAfter: Duration,
) {
    private val lenses = mutableListOf<G2LensSim>()
    private val state = MutableStateFlow(false)
    private var ticker: Job? = null
    private var sent = 0

    /** Whether the mic is streaming. */
    val on: StateFlow<Boolean> = state.asStateFlow()

    /** Packet n of the stream; tests may install real LC3. Called under the sim lock. */
    internal var packet: (Int) -> ByteArray = { synthetic(it) }

    internal fun attach(vararg lens: G2LensSim) {
        lenses += lens
    }

    /** EvenHub cmd 15. The caller (the Hub service) has already dropped it when no page is up. */
    internal fun handle(req: Request): List<Reply> {
        if (view.value.hub == null) {
            env.record(SimRecord.Dropped(env.now(), req.peer, req.service, DropReason.NoHubPage))
            return emptyList()
        }
        val enable = (req.fields.message(CONTROL_FIELD)?.int(1) ?: 0) != 0
        if (enable != state.value) {
            env.record(SimRecord.Note(env.now(), req.peer, "mic ${if (enable) "on" else "off"}"))
            if (enable) start() else stop()
        }
        val status = PbWriter().varint(1, CTR_SUCCESS)
        val body = PbWriter().varint(1, CMD_AUDIO_RESPONSE)
        req.msgId?.let { body.varint(2, it) }
        return listOf(Reply(G2Svc.reply(G2Svc.EVENHUB), body.msg(RESPONSE_FIELD, status).toByteArray(), ackAfter))
    }

    private fun start() {
        state.value = true
        schedule()
    }

    private fun stop() {
        state.value = false
        ticker?.cancel()
        ticker = null
    }

    private fun schedule() {
        ticker = env.after(PACKET_INTERVAL) { tick() }
    }

    private fun tick() {
        if (!state.value) return
        if (view.value.hub == null) {
            env.record(SimRecord.Note(env.now(), null, "mic stopped: the page is gone"))
            stop()
            return
        }
        val bytes = packet(sent++)
        for (lens in lenses) lens.connections.forEach { it.deliver(AUDIO_NOTIFY, bytes) }
        schedule()
    }

    companion object {
        /** `…6402`, the driver's own UUID so the two cannot drift. */
        val AUDIO_NOTIFY: CharId = DriverGatt.AUDIO_NOTIFY

        /** Five 10 ms frames per packet (§6); the official capture saw ~19 packets/s (`PROTOCOL_NATIVE.md` §1.5). */
        val PACKET_INTERVAL: Duration = 50.milliseconds
        const val FRAMES_PER_PACKET = 5
        const val FRAME_BYTES = 40

        /** `EvenHub_Cmd_List`: request 15, `OS_RESPONSE_AUDIO_CTR_PACKET` 16; fields per `EvenHub.proto`. */
        const val CMD_AUDIO = 15
        const val CMD_AUDIO_RESPONSE = 16
        const val CONTROL_FIELD = 18
        const val RESPONSE_FIELD = 19

        /**
         * `EvenHub_ErrorCode_List.APP_REQUEST_AUDIO_CTR_SUCCESS`. That `AudioResCmd.AudioStat` carries it, and that
         * the glasses answer cmd 15 at all, is unverified on hardware (v1 only waited for any reply).
         */
        const val CTR_SUCCESS = 13

        /** Every byte of frame f in packet n is `n + f`, so consecutive packets never repeat. */
        fun synthetic(n: Int): ByteArray = ByteArray(FRAMES_PER_PACKET * FRAME_BYTES) { (n + it / FRAME_BYTES).toByte() }
    }
}
