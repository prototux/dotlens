package net.prototux.nothingeven.core.sim.terminal

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.sim.G2Firmware
import net.prototux.nothingeven.core.sim.G2Svc
import net.prototux.nothingeven.core.sim.PbField
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.Reply
import net.prototux.nothingeven.core.sim.Request
import net.prototux.nothingeven.core.sim.has
import net.prototux.nothingeven.core.sim.int
import net.prototux.nothingeven.core.sim.message
import net.prototux.nothingeven.core.sim.messages
import net.prototux.nothingeven.core.sim.string

/**
 * SID 48, the Terminal app, decoded by hand from `terminal.proto` 2.4.1 (I13: independent of the driver). The
 * firmware's behaviour is unknown, so every rule here is the sim's reading of the schema:
 * - every phone command (1-13, 174, 255) is echoed with its msgId, others get COMM_RESP TERMINAL_ERR_FAIL (40);
 * - content, state, queries and thinking words before an OPEN, or for a session the list never named, are problems;
 * - a query replaces the overlay; the wearer's reply clears it.
 * A bare OPEN (no context) is the official prelude's `30-20` step and stays with the prelude model
 * ([claims]).
 */
internal class TerminalService(private val fw: G2Firmware) {
    val view = MutableStateFlow(TerminalView())

    /** Sends an unsolicited `30-01` frame from the right lens; wired by the GlassesSim. */
    var push: (ByteArray) -> Boolean = { false }

    /** False for the prelude's context-less OPEN (`G2_BLE_PROTOCOL.md` §4 step 9), which `PreludeService` answers. */
    fun claims(req: Request): Boolean = req.command != CMD_OPEN || req.fields.has(F_OPEN)

    fun handle(req: Request): List<Reply> {
        val cmd = req.command ?: 0
        val f = req.fields
        when (cmd) {
            CMD_OPEN -> f.message(F_OPEN)?.let(::open)
            CMD_CLOSE -> update { it.copy(open = false, query = null, closedWith = f.message(F_CLOSE)?.int(1) ?: 0) }
            CMD_ASR -> f.message(F_ASR)?.let { a -> update { it.copy(asr = a.string(1).orEmpty(), asrFinal = (a.int(3) ?: 0) != 0) } }
            CMD_STATE -> f.message(F_STATE)?.let(::state)
            CMD_UPSERT -> f.message(F_UPSERT)?.let(::upsert)
            CMD_QUERY -> f.message(F_QUERY)?.let(::query)
            CMD_ERROR -> update { it.copy(errors = it.errors + (f.message(F_ERROR)?.int(1) ?: 0)) }
            CMD_LIST -> f.message(F_LIST)?.let { l -> update { it.copy(sessions = sessions(l), current = l.int(1) ?: 0) } }
            CMD_SWITCH_RESULT, CMD_NEW_SESSION_RESULT -> {}
            CMD_SESSION_CHANGE -> f.message(F_CHANGE)?.let { c -> change(c.int(1) ?: 0) }
            CMD_SYNC -> f.message(F_SYNC)?.let(::sync)
            CMD_NEW_SESSION_START -> update { it.copy(newSessionAgent = f.message(F_NEW_START)?.int(1) ?: 0) }
            CMD_THINKING_WORD -> f.message(F_THINKING)?.let { t ->
                if (known(t.int(1) ?: 0, "thinking word")) update { it.copy(thinkingWord = t.string(2).orEmpty()) }
            }
            CMD_HEART_BEAT -> update { it.copy(heartbeats = it.heartbeats + 1) }
            else -> return listOf(commRsp(req))
        }
        return listOf(fw.ack(req))
    }

    /** The right lens dropped: the app is gone, what it showed too. */
    fun linkLost() = update { TerminalView(problems = it.problems) }

    /** A glasses -> phone notify of [cmd] carrying [body] in field [field]. */
    fun notify(cmd: Int, field: Int, body: PbWriter): Boolean =
        push(PbWriter().varint(1, cmd).varint(2, fw.nextDeviceMagic()).msg(field, body).toByteArray())

    private fun open(ctx: List<PbField>) {
        val agents = ctx.messages(1).map { (it.int(1) ?: 0) to it.string(2).orEmpty() }
        val list = ctx.message(2).orEmpty()
        update { it.copy(open = true, agents = agents, sessions = sessions(list), current = list.int(1) ?: 0, closedWith = null) }
    }

    private fun sessions(list: List<PbField>): List<SimSession> = list.messages(2).map {
        SimSession(it.int(1) ?: 0, it.string(2).orEmpty(), it.int(3) ?: 0, it.int(4) ?: 0)
    }

    private fun state(s: List<PbField>) {
        val session = s.int(1) ?: 0
        if (!known(session, "state")) return
        update { it.copy(states = it.states + (session to (s.int(2) ?: 0))) }
    }

    private fun upsert(u: List<PbField>) {
        val session = u.int(1) ?: 0
        if (!known(session, "upsert")) return
        val item = SimContent(u.int(2) ?: 0, u.int(3) ?: 0, u.string(4).orEmpty())
        if (item.kind == 0) problem("upsert ${item.id} without a kind")
        update { v ->
            val list = v.content[session].orEmpty()
            val i = list.indexOfFirst { it.id == item.id }
            val next = if (i < 0) list + item else list.toMutableList().also { it[i] = item }
            v.copy(content = v.content + (session to next))
        }
    }

    private fun query(q: List<PbField>) {
        val session = q.int(4) ?: 0
        if (!known(session, "query")) return
        val options = q.messages(3).map { (it.int(1) ?: 0) to it.string(2).orEmpty() }
        if (options.isEmpty()) problem("query ${q.int(1)} without options")
        update { it.copy(query = SimQuery(session, q.int(1) ?: 0, q.string(2).orEmpty(), options)) }
    }

    private fun sync(s: List<PbField>) {
        val session = s.int(1) ?: 0
        if (!known(session, "content sync")) return
        val begin = (s.int(2) ?: 0) == PHASE_BEGIN
        update { v ->
            when {
                begin && session in v.syncing -> v.copy(problems = v.problems + "BEGIN twice in session $session")
                !begin && session !in v.syncing -> v.copy(problems = v.problems + "END without BEGIN in session $session")
                else -> v.copy(syncing = if (begin) v.syncing + session else v.syncing - session)
            }
        }
    }

    private fun change(session: Int) {
        // A new session is named by its change before any list update carries it.
        update { v ->
            val listed = v.sessions.any { it.id == session }
            v.copy(
                current = session,
                newSessionAgent = null,
                sessions = if (listed) v.sessions else v.sessions + SimSession(session, "", v.newSessionAgent ?: 0, 0),
            )
        }
    }

    /** An open app and a session the phone named before (list, open context or change). */
    private fun known(session: Int, what: String): Boolean {
        val v = view.value
        return when {
            !v.open -> false.also { problem("$what before OPEN") }
            v.sessions.none { it.id == session } -> false.also { problem("$what for unknown session $session") }
            else -> true
        }
    }

    private fun problem(p: String) {
        fw.note(null, "terminal: $p")
        update { it.copy(problems = it.problems + p) }
    }

    private fun update(change: (TerminalView) -> TerminalView) = view.update(change)

    private fun commRsp(req: Request): Reply {
        val body = PbWriter().varint(1, CMD_COMM_RESP)
        req.msgId?.let { body.varint(2, it) }
        return Reply(G2Svc.reply(SID), body.msg(F_COMM_RESP, PbWriter().varint(1, ERR_FAIL)).toByteArray(), fw.timings.nativeAck)
    }

    companion object {
        const val SID = 0x30

        const val CMD_OPEN = 1
        const val CMD_CLOSE = 2
        const val CMD_ASR = 3
        const val CMD_STATE = 4
        const val CMD_UPSERT = 5
        const val CMD_QUERY = 6
        const val CMD_ERROR = 7
        const val CMD_LIST = 8
        const val CMD_SWITCH_RESULT = 9
        const val CMD_SESSION_CHANGE = 10
        const val CMD_NEW_SESSION_RESULT = 11
        const val CMD_SYNC = 12
        const val CMD_NEW_SESSION_START = 13
        const val CMD_START = 161
        const val CMD_VOICE = 162
        const val CMD_QUERY_REPLY = 163
        const val CMD_INTERRUPT = 164
        const val CMD_SWITCH = 165
        const val CMD_NEW_SESSION = 166
        const val CMD_DISPLAY = 167
        const val CMD_NEW_SESSION_CANCEL = 168
        const val CMD_EXIT = 171
        const val CMD_THINKING_WORD = 174
        const val CMD_COMM_RESP = 240
        const val CMD_HEART_BEAT = 255

        const val F_OPEN = 3
        const val F_CLOSE = 4
        const val F_ASR = 5
        const val F_STATE = 6
        const val F_UPSERT = 7
        const val F_QUERY = 8
        const val F_LIST = 10
        const val F_CHANGE = 12
        const val F_SYNC = 14
        const val F_ERROR = 15
        const val F_NEW_START = 16
        const val F_START = 20
        const val F_EXIT = 21
        const val F_VOICE = 22
        const val F_QUERY_REPLY = 23
        const val F_INTERRUPT = 24
        const val F_SWITCH = 25
        const val F_NEW_SESSION = 26
        const val F_NEW_SESSION_CANCEL = 27
        const val F_DISPLAY = 28
        const val F_THINKING = 33
        const val F_COMM_RESP = 40

        const val PHASE_BEGIN = 1
        const val ERR_FAIL = 1
    }
}
