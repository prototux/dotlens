package net.prototux.nothingeven.core.sim.teleprompt

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.sim.G2Firmware
import net.prototux.nothingeven.core.sim.G2Svc
import net.prototux.nothingeven.core.sim.PbField
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.Reply
import net.prototux.nothingeven.core.sim.Request
import net.prototux.nothingeven.core.sim.SimEnv
import net.prototux.nothingeven.core.sim.bytes
import net.prototux.nothingeven.core.sim.int
import net.prototux.nothingeven.core.sim.message
import net.prototux.nothingeven.core.sim.messages
import net.prototux.nothingeven.core.sim.string
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

enum class PrompterState { Closed, Running, Paused }

/** `TelepromptSetting` as received (`teleprompt.proto` 2.4.1 field names). */
data class SimPrompterSettings(
    val mode: Int,
    val startPage: Int,
    val startLine: Int,
    val totalPages: Int,
    val totalLines: Int,
    val displayWidth: Int,
    val scrollIntervalMs: Int,
    val countdownSeconds: Int,
    val displayLines: Int,
    val scrollMode: Int,
)

/** The Teleprompt app as the firmware draws it; [position] is the top visible line over the whole script. */
data class TeleprompterView(
    val state: PrompterState = PrompterState.Closed,
    val mode: Int = MODE_MANUAL,
    val settings: SimPrompterSettings? = null,
    val files: List<Pair<String, String>> = emptyList(),
    val menuMode: Int? = null,
    val pages: Map<Int, List<String>> = emptyMap(),
    val position: Int = 0,
    val pageRequests: Int = 0,
    val aiSyncs: Int = 0,
    val heartbeats: Int = 0,
    val modeAnswers: Int = 0,
    val problems: List<String> = emptyList(),
) {
    /** The lines on screen from [position]; null where the page has not arrived. */
    val visible: List<String?>
        get() {
            val count = settings?.displayLines?.takeIf { it > 0 } ?: 0
            val total = settings?.totalLines ?: 0
            return (position until minOf(position + count, total)).map { pages[it / LINES]?.getOrNull(it % LINES) }
        }

    companion object {
        const val LINES = 10
        const val MODE_AI = 0
        const val MODE_MANUAL = 1
        const val MODE_AUTO = 2
    }
}

/**
 * SID 6, the native Teleprompt app, decoded by hand from `teleprompt.proto` 2.4.1 (I13). Modelled rules, with their
 * sources (evenapp v1 `docs/PROTOCOL_NATIVE.md` §4):
 * - every phone command but the heartbeat and the mode-switch answer gets COMM_RESP (166) `{12:{}}` echoing the
 *   msgId (§4.2 ACK; the echo is the sim's assumption); CLOSE is also answered with STATUS_NOTIFY `{7:{1:4}}`
 *   (VERIFIED capture);
 * - the glasses pull the pages they lack with PAGE_DATA_REQUEST, [PULL_DEBOUNCE] after a start or a move, in a
 *   window of [BEHIND] pages behind and [AHEAD] ahead, asking again after [RETRY] (§4.1 [F]); the 20-page cache
 *   limit is not modelled;
 * - a `displayWidth` under [MIN_PIXEL_WIDTH] is a character count, not pixels (v1 LIVE: 25 gave three words per
 *   line); a page starting with a newline shifts every line (v1 LIVE); a page over [MAX_PAGE_BYTES] or with more
 *   than 10 lines does not fit; an AI sync outside AI mode is a problem; the file list holds 20 entries.
 */
internal class TeleprompterService(private val fw: G2Firmware, private val env: SimEnv) {
    val view = MutableStateFlow(TeleprompterView())

    /** Sends an unsolicited `06-01` frame from the right lens; wired by the glasses sim. */
    var push: (ByteArray) -> Boolean = { false }

    private val asked = mutableSetOf<Int>()
    private var pull: Job? = null
    private var retry: Job? = null

    fun handle(req: Request): List<Reply> {
        when (req.command ?: 0) {
            CMD_CONTROL -> control(req.fields)
            CMD_FILE_LIST -> fileList(req.fields)
            CMD_PAGE_DATA -> page(req.fields)
            CMD_AI_SYNC -> aiSync(req.fields)
            CMD_MODE_RSP -> return emptyList<Reply>().also { update { it.copy(modeAnswers = it.modeAnswers + 1) } }
            CMD_HEARTBEAT -> return emptyList<Reply>().also { update { it.copy(heartbeats = it.heartbeats + 1) } }
            else -> return fw.unmodelled(req)
        }
        val body = PbWriter().varint(1, CMD_COMM_RESP)
        req.msgId?.let { body.varint(2, it) }
        return listOf(Reply(G2Svc.reply(SID), body.msg(F_COMM_RESP, PbWriter()).toByteArray(), fw.timings.nativeAck))
    }

    fun send(cmd: Int, field: Int, body: PbWriter): Boolean =
        push(PbWriter().varint(1, cmd).varint(2, fw.nextDeviceMagic()).msg(field, body).toByteArray())

    /** The wearer scrolled by [lines]: SCROLL_SYNC, then the pages around the new position. */
    fun scroll(lines: Int): Boolean {
        val v = view.value
        val total = v.settings?.totalLines ?: return false
        if (v.state == PrompterState.Closed) return false
        val to = (v.position + lines).coerceIn(0, maxOf(0, total - 1))
        update { it.copy(position = to) }
        schedulePull()
        return send(CMD_SCROLL_SYNC, F_SCROLL_SYNC, PbWriter().varint(1, to / LINES).varint(2, to % LINES))
    }

    /** A double tap: the app closes and says so with STATUS_NOTIFY CLOSE (§4.2). */
    fun closeByWearer(): Boolean {
        closed()
        return send(CMD_STATUS, F_STATUS, PbWriter().varint(1, CTRL_CLOSE))
    }

    fun linkLost() = closed()

    private fun control(f: List<PbField>) {
        val c = f.message(F_CONTROL) ?: return
        when (c.int(1) ?: 0) {
            CTRL_START -> start(c.message(2))
            CTRL_PAUSE -> update { it.copy(state = PrompterState.Paused) }
            CTRL_RESUME -> update { it.copy(state = PrompterState.Running) }
            CTRL_CLOSE -> {
                closed()
                send(CMD_STATUS, F_STATUS, PbWriter().varint(1, CTRL_CLOSE))
            }
            else -> {}
        }
    }

    private fun start(s: List<PbField>?) {
        val settings = SimPrompterSettings(
            mode = s?.int(1) ?: MODE_AI, startPage = s?.int(2) ?: 0, startLine = s?.int(3) ?: 0,
            totalPages = s?.int(4) ?: 0, totalLines = s?.int(5) ?: 0, displayWidth = s?.int(6) ?: 0,
            scrollIntervalMs = s?.int(7) ?: 0, countdownSeconds = s?.int(8) ?: 0, displayLines = s?.int(9) ?: 0,
            scrollMode = s?.int(10) ?: 0,
        )
        if (settings.displayWidth < MIN_PIXEL_WIDTH) problem("displayWidth ${settings.displayWidth} is not a pixel width")
        asked.clear()
        update {
            it.copy(
                state = PrompterState.Running, mode = settings.mode, settings = settings, pages = emptyMap(),
                position = settings.startPage * LINES + settings.startLine,
            )
        }
        schedulePull()
    }

    private fun page(f: List<PbField>) {
        val p = f.message(F_PAGE_DATA) ?: return
        val id = p.int(1) ?: 0
        val raw = p.bytes(3) ?: ByteArray(0)
        val text = raw.decodeToString()
        if (text.startsWith("\n")) problem("page $id starts with a newline")
        if (raw.size > MAX_PAGE_BYTES) problem("page $id is ${raw.size} B, over $MAX_PAGE_BYTES")
        val lines = text.removeSuffix("\n").removeSuffix(" ").split("\n")
        if (lines.size > LINES) problem("page $id has ${lines.size} lines")
        if ((p.int(2) ?: 0) != lines.size) problem("page $id says ${p.int(2) ?: 0} lines for ${lines.size}")
        asked -= id
        update { it.copy(pages = it.pages + (id to lines)) }
    }

    private fun aiSync(f: List<PbField>) {
        val s = f.message(F_AI_SYNC) ?: return
        if (view.value.mode != MODE_AI) problem("AI sync outside AI mode")
        val line = (s.int(1) ?: 0) * LINES + (s.int(2) ?: 0)
        update { it.copy(position = line, aiSyncs = it.aiSyncs + 1) }
        schedulePull()
    }

    private fun fileList(f: List<PbField>) {
        val l = f.message(F_FILE_LIST) ?: return
        val files = l.messages(1).map { it.string(1).orEmpty() to it.string(2).orEmpty() }
        if (files.size > MAX_FILES) problem("${files.size} files, the list holds $MAX_FILES")
        val menuMode = l.message(2)?.let { it.int(1) ?: MODE_AI }
        update { it.copy(files = files.take(MAX_FILES), menuMode = menuMode) }
    }

    private fun schedulePull() {
        pull?.cancel()
        pull = env.after(PULL_DEBOUNCE) { requestMissing() }
    }

    private fun requestMissing() {
        val v = view.value
        val total = v.settings?.totalPages ?: return
        if (v.state == PrompterState.Closed) return
        val here = v.position / LINES
        val wanted = (here - BEHIND..here + AHEAD).filter { it in 0 until total && it !in v.pages && it !in asked }
        for (page in wanted) {
            asked += page
            update { it.copy(pageRequests = it.pageRequests + 1) }
            send(CMD_PAGE_REQUEST, F_PAGE_REQUEST, PbWriter().varint(1, page))
        }
        if (wanted.isNotEmpty()) {
            retry?.cancel()
            retry = env.after(RETRY) {
                asked.clear()
                requestMissing()
            }
        }
    }

    private fun closed() {
        pull?.cancel()
        retry?.cancel()
        asked.clear()
        update { it.copy(state = PrompterState.Closed) }
    }

    private fun problem(p: String) {
        fw.note(null, "teleprompt: $p")
        update { it.copy(problems = it.problems + p) }
    }

    private fun update(change: (TeleprompterView) -> TeleprompterView) = view.update(change)

    companion object {
        const val SID = 0x06
        const val LINES = TeleprompterView.LINES
        const val MODE_AI = TeleprompterView.MODE_AI
        const val MODE_MANUAL = TeleprompterView.MODE_MANUAL

        /** §4.1 [F] `g2-teleprompt-page-data-recovery.md`: 5 behind, 8 ahead, 500 ms debounce, 5 s retry. */
        const val BEHIND = 5
        const val AHEAD = 8
        val PULL_DEBOUNCE: Duration = 500.milliseconds
        val RETRY: Duration = 5.seconds

        /** Ours: any real pixel width is far above a character count (v1 sent 25, the firmware uses 567). */
        const val MIN_PIXEL_WIDTH = 100
        const val MAX_PAGE_BYTES = 1024
        const val MAX_FILES = 20

        const val CMD_CONTROL = 1
        const val CMD_FILE_LIST = 2
        const val CMD_PAGE_DATA = 3
        const val CMD_AI_SYNC = 4
        const val CMD_STATUS = 161
        const val CMD_FILE_LIST_REQUEST = 162
        const val CMD_FILE_SELECT = 163
        const val CMD_PAGE_REQUEST = 164
        const val CMD_SCROLL_SYNC = 165
        const val CMD_COMM_RESP = 166
        const val CMD_MODE_REQUEST = 168
        const val CMD_MODE_RSP = 169
        const val CMD_END_SESSION = 170
        const val CMD_HEARTBEAT = 255

        const val CTRL_START = 1
        const val CTRL_PAUSE = 2
        const val CTRL_RESUME = 3
        const val CTRL_CLOSE = 4

        const val F_CONTROL = 3
        const val F_FILE_LIST = 4
        const val F_PAGE_DATA = 5
        const val F_AI_SYNC = 6
        const val F_STATUS = 7
        const val F_FILE_LIST_REQUEST = 8
        const val F_FILE_SELECT = 9
        const val F_PAGE_REQUEST = 10
        const val F_SCROLL_SYNC = 11
        const val F_COMM_RESP = 12
        const val F_MODE_REQUEST = 15
        const val F_END_SESSION = 17
    }
}
