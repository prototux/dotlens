package net.prototux.nothingeven.core.sim.translate

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.sim.G2Firmware
import net.prototux.nothingeven.core.sim.G2Svc
import net.prototux.nothingeven.core.sim.PbField
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.Reply
import net.prototux.nothingeven.core.sim.Request
import net.prototux.nothingeven.core.sim.SimEnv
import net.prototux.nothingeven.core.sim.int
import net.prototux.nothingeven.core.sim.message
import net.prototux.nothingeven.core.sim.messages
import net.prototux.nothingeven.core.sim.string
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

enum class AppState { Closed, Open, Paused }

/** One line the glasses show: the heard text and its translation. */
data class TranslatedLine(val source: String, val translation: String, val final: Boolean)

/** The Translate app as the firmware draws it. [lines] holds the final lines; [partial] the growing one. */
data class TranslateView(
    val state: AppState = AppState.Closed,
    val pair: String = "",
    val srcKey: String = "",
    val dstKey: String = "",
    val languages: List<Pair<String, String>> = emptyList(),
    val useAudio: Int = 0,
    val lines: List<TranslatedLine> = emptyList(),
    val partial: TranslatedLine? = null,
    val heartbeats: Int = 0,
    val opens: Int = 0,
    val languageAnswers: Int = 0,
    val problems: List<String> = emptyList(),
)

/**
 * SID 5, the native Translate app, decoded by hand from `translate.proto` 2.4.1 (I13). Modelled rules, with their
 * sources (evenapp v1 `docs/PROTOCOL_NATIVE.md` §0.2, §6):
 * - every phone command is answered with COMM_RESP (162) `{7:{1 errorCode}}` echoing the msgId (echo: the sim's
 *   assumption); a magic repeated within [DUPLICATE_WINDOW] gets errorCode [MAGIC_DUPLICATE] (§6; §0.2 names 13 for
 *   the same rule, the sim follows §6);
 * - an OPEN without `langList` leaves the picker empty: the menu "closes itself" (v1 LIVE), a problem here;
 * - RESULT outside an open session is not shown.
 * Not modelled: a heartbeat deadline (unknown).
 */
internal class TranslateService(private val fw: G2Firmware, private val env: SimEnv) {
    val view = MutableStateFlow(TranslateView())

    /** Sends an unsolicited `05-01` frame from the right lens; wired by the glasses sim. */
    var push: (ByteArray) -> Boolean = { false }

    /** The next [refusals] OPENs are answered with [MAGIC_DUPLICATE], as if the magic were stale. */
    var refusals = 0

    private val recentMagic = mutableMapOf<Long, Duration>()

    fun handle(req: Request): List<Reply> {
        val magic = req.msgId
        val now = env.now()
        recentMagic.entries.removeAll { now - it.value >= DUPLICATE_WINDOW }
        if (magic != null && magic in recentMagic) return listOf(resp(req, MAGIC_DUPLICATE))
        magic?.let { recentMagic[it] = now }
        return when (req.command ?: 0) {
            CMD_CTRL -> ctrl(req)
            CMD_RESULT -> result(req.fields)
            // Neither is answered: the phone sends both without waiting (the firmware's answer is unknown).
            CMD_LANG_RSP -> return emptyList<Reply>().also { update { it.copy(languageAnswers = it.languageAnswers + 1) } }
            CMD_HEARTBEAT -> return emptyList<Reply>().also { update { it.copy(heartbeats = it.heartbeats + 1) } }
            else -> return fw.unmodelled(req)
        }.ifEmpty { listOf(resp(req, OK)) }
    }

    /** The wearer opened, paused, resumed or closed Translate on the glasses. */
    fun notify(cmd: Int): Boolean {
        when (cmd) {
            CMD_OPEN, CMD_RESUME -> if (view.value.state == AppState.Paused) update { it.copy(state = AppState.Open) }
            CMD_PAUSE -> update { it.copy(state = AppState.Paused) }
            CMD_CLOSE -> update { it.copy(state = AppState.Closed, partial = null) }
        }
        return send(CMD_NOTIFY, F_NOTIFY, PbWriter().varint(1, cmd))
    }

    fun pickLanguage(key: String): Boolean = send(CMD_LANG_REQ, F_LANG_REQ, PbWriter().string(1, key))

    fun linkLost() {
        recentMagic.clear()
        update { it.copy(state = AppState.Closed, partial = null) }
    }

    private fun ctrl(req: Request): List<Reply> {
        val c = req.fields.message(F_CTRL) ?: return emptyList()
        when (c.int(1) ?: 0) {
            CMD_OPEN -> {
                if (refusals > 0) {
                    refusals--
                    return listOf(resp(req, MAGIC_DUPLICATE))
                }
                val languages = c.messages(5).map { it.string(1).orEmpty() to it.string(2).orEmpty() }
                if (languages.isEmpty()) problem("OPEN without langList: the language picker closes itself")
                update {
                    it.copy(
                        state = AppState.Open, pair = c.string(2).orEmpty(), srcKey = c.string(6).orEmpty(), dstKey = c.string(7).orEmpty(),
                        languages = languages, useAudio = c.int(3) ?: 0, opens = it.opens + 1,
                    )
                }
            }
            CMD_CLOSE -> update { it.copy(state = AppState.Closed, partial = null) }
            else -> fw.note(req.peer, "translate ctrl ${c.int(1)} not modelled")
        }
        return emptyList()
    }

    private fun result(f: List<PbField>): List<Reply> {
        val r = f.message(F_RESULT) ?: return emptyList()
        if (view.value.state == AppState.Closed) {
            problem("RESULT outside a session")
            return emptyList()
        }
        val line = TranslatedLine(r.string(1).orEmpty(), r.string(2).orEmpty(), (r.int(4) ?: 0) != 0)
        update { v -> if (line.final) v.copy(lines = v.lines + line, partial = null) else v.copy(partial = line) }
        return emptyList()
    }

    private fun send(cmd: Int, field: Int, body: PbWriter): Boolean =
        push(PbWriter().varint(1, cmd).varint(2, fw.nextDeviceMagic()).msg(field, body).toByteArray())

    private fun resp(req: Request, code: Int): Reply {
        val body = PbWriter().varint(1, CMD_COMM_RESP)
        req.msgId?.let { body.varint(2, it) }
        val status = PbWriter()
        if (code != OK) status.varint(1, code)
        return Reply(G2Svc.reply(SID), body.msg(F_RESP, status).toByteArray(), fw.timings.nativeAck)
    }

    private fun problem(p: String) {
        fw.note(null, "translate: $p")
        update { it.copy(problems = it.problems + p) }
    }

    private fun update(change: (TranslateView) -> TranslateView) = view.update(change)

    companion object {
        const val SID = 0x05

        /** §0.2 [F] `pb_service_translate.c:222`: a repeat within 3000 ms is rejected. */
        val DUPLICATE_WINDOW: Duration = 3_000.milliseconds

        const val OK = 0
        const val MAGIC_DUPLICATE = 66

        const val CMD_CTRL = 1
        const val CMD_RESULT = 2
        const val CMD_NOTIFY = 161
        const val CMD_COMM_RESP = 162
        const val CMD_LANG_REQ = 164
        const val CMD_LANG_RSP = 165
        const val CMD_HEARTBEAT = 255

        const val CMD_OPEN = 1
        const val CMD_CLOSE = 2
        const val CMD_PAUSE = 3
        const val CMD_RESUME = 4

        const val F_CTRL = 3
        const val F_RESULT = 4
        const val F_NOTIFY = 5
        const val F_RESP = 7
        const val F_LANG_REQ = 9
    }
}
