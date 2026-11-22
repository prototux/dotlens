package net.prototux.nothingeven.core.sim.notes

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.sim.G2Firmware
import net.prototux.nothingeven.core.sim.G2Svc
import net.prototux.nothingeven.core.sim.PbField
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.Reply
import net.prototux.nothingeven.core.sim.Request
import net.prototux.nothingeven.core.sim.bytes
import net.prototux.nothingeven.core.sim.int
import net.prototux.nothingeven.core.sim.message
import net.prototux.nothingeven.core.sim.messages
import net.prototux.nothingeven.core.sim.string
import net.prototux.nothingeven.core.sim.varint

/** A list row as drawn. */
data class SimNoteRow(val id: String, val title: String, val summary: String, val time: String, val pinned: Boolean)

/** The open note: its meta, and the pages that came, by page number. */
data class SimNoteDetail(val id: String, val title: String, val pinned: Boolean, val pages: Int, val lines: Int, val texts: Map<Int, String> = emptyMap())

/**
 * The notes app as drawn: open or not, the list and whether more follows, the open note, the voice draft (with
 * the answer's `isFinal`), refresh and invalidate counts, the phone's network flag, and broken rules.
 */
data class NoteView(
    val open: Boolean = false,
    val rows: List<SimNoteRow> = emptyList(),
    val more: Boolean = false,
    val detail: SimNoteDetail? = null,
    val missing: Set<String> = emptySet(),
    val draft: String = "",
    val draftFinal: Boolean = false,
    val refreshes: Int = 0,
    val invalidated: List<String> = emptyList(),
    val offline: Boolean = false,
    val problems: List<String> = emptyList(),
)

/**
 * SID 18, the 2.4.1 notes app, decoded by hand from `note.proto` (I13). Never seen on the wire, so this models the
 * sim's reading of the schema: the glasses ask with 161-168 notifies carrying a requestId, the phone answers with
 * 1-6 echoing it, each phone message gets COMM_RESP 166 `{ackedCommand, errorCode}` with its magic. Answers to a
 * requestId never asked, a draft `replaceFrom` past the shown text, and commands outside 1-6 are problems.
 */
internal class NoteService(private val fw: G2Firmware) {
    val view = MutableStateFlow(NoteView())

    /** Sends an unsolicited `12-01` frame from the right lens; wired by GlassesSim. */
    var push: (ByteArray) -> Boolean = { false }

    private val asked = mutableSetOf<Int>()
    private var nextRequest = 1

    fun handle(req: Request): List<Reply> {
        val cmd = req.command ?: 0
        val ok = when (cmd) {
            CMD_LIST -> req.fields.message(F_LIST)?.let(::list)
            CMD_META -> req.fields.message(F_META)?.let(::meta)
            CMD_PAGE -> req.fields.message(F_PAGE)?.let(::page)
            CMD_CONTROL -> req.fields.message(F_CONTROL)?.let(::control)
            CMD_DRAFT -> req.fields.message(F_DRAFT)?.let(::draft)
            CMD_NETWORK -> (req.fields.message(F_NETWORK) ?: emptyList()).let { m -> view.update { it.copy(offline = (m.varint(1) ?: 0) != 0L) } }
            else -> null.also { problem("phone sent command $cmd") }
        }
        val code = if (ok == null) NOT_SUPPORT else 0
        val resp = PbWriter().varint(1, cmd).apply { if (code != 0) varint(2, code) }
        val out = PbWriter().varint(1, CMD_COMM_RESP)
        req.msgId?.let { out.varint(2, it) }
        return listOf(Reply(G2Svc.reply(SID), out.msg(F_COMM_RESP, resp).toByteArray(), fw.timings.nativeAck))
    }

    fun linkLost() {
        asked.clear()
        view.update { it.copy(open = false) }
    }

    /** STATUS_NOTIFY START (entry 1 foreground, 2 background) or CLOSE. */
    fun status(open: Boolean, background: Boolean = false): Boolean {
        view.update { it.copy(open = open, detail = if (open) it.detail else null) }
        val body = PbWriter().varint(1, if (open) CTRL_START else CTRL_CLOSE).varint(2, if (background) 2 else 1)
        return notify(CMD_STATUS, F_STATUS, body)
    }

    /** LIST_REQUEST; [dir] 0 init, 1 up, 2 down. Returns the requestId, or null when nothing was sent. */
    fun requestList(dir: Int, from: String?): Int? = request { id ->
        val body = PbWriter().varint(1, dir).varint(3, id)
        from?.let { body.string(2, it) }
        notify(CMD_LIST_REQ, F_LIST_REQ, body)
    }

    fun requestDetail(noteId: String): Int? = request { id -> notify(CMD_DETAIL_REQ, F_DETAIL_REQ, PbWriter().string(1, noteId).varint(2, id)) }

    fun requestPage(noteId: String, page: Int): Int? =
        request { id -> notify(CMD_PAGE_REQ, F_PAGE_REQ, PbWriter().string(1, noteId).varint(2, page).varint(3, id)) }

    /** DRAFT_CONTROL: 1 create, 2 undo, 3 save, 4 discard. Create and discard clear the draft. */
    fun draftControl(action: Int): Boolean {
        if (action == 1 || action == 4) view.update { it.copy(draft = "", draftFinal = false) }
        return notify(CMD_DRAFT_CONTROL, F_DRAFT_CONTROL, PbWriter().varint(1, action))
    }

    /** DRAFT_VOICE_CONTROL: 1 start, 2 stop by the wearer, 3 stop by timeout. */
    fun voiceControl(action: Int): Boolean = notify(CMD_VOICE_CONTROL, F_VOICE_CONTROL, PbWriter().varint(1, action))

    private fun request(send: (Int) -> Boolean): Int? {
        val id = nextRequest++
        asked += id
        return id.takeIf { send(it) }
    }

    private fun list(m: List<PbField>) {
        answered(m.int(10) ?: 0, "list")
        val rows = m.messages(7).map { SimNoteRow(it.string(1).orEmpty(), it.string(4).orEmpty(), it.string(5).orEmpty(), it.string(2).orEmpty(), (it.varint(3) ?: 0) != 0L) }
        val more = (m.int(4) ?: 0) == BATCH_OK
        view.update { v ->
            when (m.int(3) ?: 0) {
                DIR_UP -> v.copy(rows = rows + v.rows, more = more)
                DIR_DOWN -> v.copy(rows = v.rows + rows, more = more)
                else -> v.copy(rows = rows, more = more)
            }
        }
    }

    private fun meta(m: List<PbField>) {
        answered(m.int(8) ?: 0, "detail")
        val id = m.string(1).orEmpty()
        if ((m.int(7) ?: 0) != 0) {
            view.update { it.copy(detail = null, missing = it.missing + id) }
            return
        }
        val d = SimNoteDetail(id, m.string(2).orEmpty(), (m.varint(4) ?: 0) != 0L, m.int(5) ?: 0, m.int(6) ?: 0)
        view.update { it.copy(detail = d) }
    }

    private fun page(m: List<PbField>) {
        answered(m.int(6) ?: 0, "page")
        val id = m.string(1).orEmpty()
        val number = m.int(2) ?: 0
        view.update { v ->
            val d = v.detail?.takeIf { it.id == id } ?: return@update v.copy(problems = v.problems + "page of $id, which is not open")
            if (number >= d.pages) return@update v.copy(problems = v.problems + "page $number of $id, which has ${d.pages}")
            v.copy(detail = d.copy(texts = d.texts + (number to m.string(4).orEmpty())))
        }
    }

    private fun control(m: List<PbField>) {
        when (m.int(1) ?: 0) {
            CTRL_REFRESH -> view.update { it.copy(refreshes = it.refreshes + 1) }
            CTRL_DETAIL_INVALID -> view.update { it.copy(invalidated = it.invalidated + m.string(4).orEmpty()) }
            else -> fw.note(null, "note control ${m.int(1)} not modelled")
        }
    }

    private fun draft(m: List<PbField>) {
        val from = m.int(1) ?: 0
        val text = m.bytes(2)?.decodeToString().orEmpty()
        view.update { v ->
            val bad = from > v.draft.length
            v.copy(
                draft = v.draft.take(from) + text,
                draftFinal = (m.varint(4) ?: 0) != 0L,
                problems = if (bad) v.problems + "replaceFrom $from past the ${v.draft.length} characters shown" else v.problems,
            )
        }
    }

    private fun answered(requestId: Int, what: String) {
        if (!asked.remove(requestId)) problem("$what answer for requestId $requestId, never asked")
    }

    private fun notify(cmd: Int, field: Int, body: PbWriter): Boolean =
        push(PbWriter().varint(1, cmd).varint(2, fw.nextDeviceMagic()).msg(field, body).toByteArray())

    private fun problem(p: String) = view.update { it.copy(problems = it.problems + p) }

    companion object {
        const val SID = 18
        private const val CMD_LIST = 1
        private const val CMD_META = 2
        private const val CMD_PAGE = 3
        private const val CMD_CONTROL = 4
        private const val CMD_DRAFT = 5
        private const val CMD_NETWORK = 6
        private const val CMD_STATUS = 161
        private const val CMD_LIST_REQ = 162
        private const val CMD_DETAIL_REQ = 163
        private const val CMD_PAGE_REQ = 164
        private const val CMD_COMM_RESP = 166
        private const val CMD_DRAFT_CONTROL = 167
        private const val CMD_VOICE_CONTROL = 168
        private const val F_LIST = 3
        private const val F_META = 4
        private const val F_PAGE = 5
        private const val F_CONTROL = 6
        private const val F_LIST_REQ = 7
        private const val F_DETAIL_REQ = 8
        private const val F_PAGE_REQ = 9
        private const val F_STATUS = 11
        private const val F_COMM_RESP = 12
        private const val F_DRAFT = 13
        private const val F_DRAFT_CONTROL = 14
        private const val F_VOICE_CONTROL = 15
        private const val F_NETWORK = 16
        private const val CTRL_START = 1
        private const val CTRL_CLOSE = 2
        private const val CTRL_REFRESH = 4
        private const val CTRL_DETAIL_INVALID = 5
        private const val DIR_UP = 1
        private const val DIR_DOWN = 2
        private const val BATCH_OK = 0
        private const val NOT_SUPPORT = 8
    }
}
