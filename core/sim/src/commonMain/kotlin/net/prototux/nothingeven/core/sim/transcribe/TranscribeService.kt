package net.prototux.nothingeven.core.sim.transcribe

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.sim.G2Firmware
import net.prototux.nothingeven.core.sim.G2Svc
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.Reply
import net.prototux.nothingeven.core.sim.Request
import net.prototux.nothingeven.core.sim.SimEnv
import net.prototux.nothingeven.core.sim.int
import net.prototux.nothingeven.core.sim.message
import net.prototux.nothingeven.core.sim.string
import net.prototux.nothingeven.core.sim.translate.AppState

/** The Transcribe app as the firmware would draw it: final [lines] and the growing [partial]. */
data class TranscribeView(
    val state: AppState = AppState.Closed,
    val lines: List<String> = emptyList(),
    val partial: String? = null,
    val heartbeats: Int = 0,
    val problems: List<String> = emptyList(),
)

/**
 * SID 10, Transcribe, decoded by hand from `transcribe.proto` 2.4.1 (I13). evenapp v1 found no firmware handler
 * for it (`PROTOCOL_NATIVE.md` §6, INFERRED unsupported), so [supported] false drops every frame unanswered; true
 * models it like Translate: COMM_RESP (162) `{6:{1 errorCode}}` echoing the msgId, RESULT only in a session.
 */
internal class TranscribeService(private val fw: G2Firmware) {
    val view = MutableStateFlow(TranscribeView())
    var supported = true

    /** Sends an unsolicited `0a-01` frame from the right lens; wired by the glasses sim. */
    var push: (ByteArray) -> Boolean = { false }

    fun handle(req: Request): List<Reply> {
        if (!supported) {
            fw.note(req.peer, "transcribe: no handler for SID 10, frame ignored")
            return emptyList()
        }
        when (req.command ?: 0) {
            CMD_CTRL -> when (req.fields.message(F_CTRL)?.int(1) ?: 0) {
                CMD_OPEN -> update { it.copy(state = AppState.Open) }
                CMD_CLOSE -> update { it.copy(state = AppState.Closed, partial = null) }
                else -> fw.note(req.peer, "transcribe ctrl not modelled")
            }
            CMD_RESULT -> result(req)
            CMD_HEARTBEAT -> return emptyList<Reply>().also { update { it.copy(heartbeats = it.heartbeats + 1) } }
            else -> return fw.unmodelled(req)
        }
        val body = PbWriter().varint(1, CMD_COMM_RESP)
        req.msgId?.let { body.varint(2, it) }
        return listOf(Reply(G2Svc.reply(SID), body.msg(F_RESP, PbWriter()).toByteArray(), fw.timings.nativeAck))
    }

    fun notify(cmd: Int): Boolean {
        when (cmd) {
            CMD_PAUSE -> update { it.copy(state = AppState.Paused) }
            CMD_RESUME -> if (view.value.state == AppState.Paused) update { it.copy(state = AppState.Open) }
            CMD_CLOSE -> update { it.copy(state = AppState.Closed, partial = null) }
        }
        return push(PbWriter().varint(1, CMD_NOTIFY).varint(2, fw.nextDeviceMagic()).msg(F_NOTIFY, PbWriter().varint(1, cmd)).toByteArray())
    }

    fun linkLost() = update { it.copy(state = AppState.Closed, partial = null) }

    private fun result(req: Request) {
        val r = req.fields.message(F_RESULT) ?: return
        if (view.value.state == AppState.Closed) {
            fw.note(req.peer, "transcribe: RESULT outside a session")
            update { it.copy(problems = it.problems + "RESULT outside a session") }
            return
        }
        val text = r.string(1).orEmpty()
        if ((r.int(3) ?: 0) != 0) update { it.copy(lines = it.lines + text, partial = null) } else update { it.copy(partial = text) }
    }

    private fun update(change: (TranscribeView) -> TranscribeView) = view.update(change)

    companion object {
        const val SID = 0x0A

        const val CMD_CTRL = 1
        const val CMD_RESULT = 2
        const val CMD_NOTIFY = 161
        const val CMD_COMM_RESP = 162
        const val CMD_HEARTBEAT = 255

        const val CMD_OPEN = 1
        const val CMD_CLOSE = 2
        const val CMD_PAUSE = 3
        const val CMD_RESUME = 4

        const val F_CTRL = 3
        const val F_RESULT = 4
        const val F_NOTIFY = 5
        const val F_RESP = 6
    }
}

/** The wearer in the Transcribe app; false when nobody is connected to the right lens. */
class TranscribeSim internal constructor(private val env: SimEnv, private val service: TranscribeService) {
    val view: StateFlow<TranscribeView> = service.view.asStateFlow()

    /** Before connecting: false models firmware without the service (v1's inference). */
    suspend fun setSupported(supported: Boolean) = env.locked { service.supported = supported }

    suspend fun open(): Boolean = env.locked { service.notify(TranscribeService.CMD_OPEN) }

    suspend fun pause(): Boolean = env.locked { service.notify(TranscribeService.CMD_PAUSE) }

    suspend fun close(): Boolean = env.locked { service.notify(TranscribeService.CMD_CLOSE) }
}
