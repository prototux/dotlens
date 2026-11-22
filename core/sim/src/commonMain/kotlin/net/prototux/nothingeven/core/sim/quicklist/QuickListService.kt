package net.prototux.nothingeven.core.sim.quicklist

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
import net.prototux.nothingeven.core.sim.varint

/** A row as the glasses keep it. */
data class SimQuickRow(val uid: Int, val title: String, val done: Boolean)

/** The QuickList the glasses show, how many paging answers came, and which rules the phone broke. */
data class QuickListView(val rows: List<SimQuickRow> = emptyList(), val pageAnswers: Int = 0, val problems: List<String> = emptyList())

/**
 * SID 12, decoded by hand from `quicklist.proto` (I13: independent of the driver). Modelled rules, v1
 * `PROTOCOL_NATIVE.md` §8: MULT_ITEMS FULL_UPDATE replaces the list (total 0 empties it), ADD answers paging,
 * MODIFY/DELETE edit rows, ITEM changes one row; more than 20 rows, a title over 200 B or without its trailing
 * NUL are problems; every request is echoed with its magic (cmd, magic and a short payload).
 */
internal class QuickListService(private val fw: G2Firmware) {
    val view = MutableStateFlow(QuickListView())

    /** Sends an unsolicited `0c-01` frame from the right lens; wired by GlassesSim. */
    var push: (ByteArray) -> Boolean = { false }

    fun handle(req: Request): List<Reply> {
        val echo = PbWriter().varint(1, req.command ?: 0)
        req.msgId?.let { echo.varint(2, it) }
        when (req.command) {
            CMD_ITEM -> req.fields.message(F_ITEM)?.let { item ->
                change(listOf(row(item)), replace = false)
                echo.msg(F_ITEM, PbWriter().varint(1, item.int(1) ?: 0).varint(2, item.int(2) ?: 0).varint(3, item.int(3) ?: 0))
            }
            CMD_MULTI -> req.fields.message(F_MULTI)?.let { m ->
                multi(m)
                echo.msg(F_MULTI, PbWriter().varint(1, m.int(1) ?: 0).varint(2, m.int(2) ?: 0))
            }
            CMD_EVENT -> {}
            else -> fw.note(req.peer, "quicklist cmd ${req.command} not modelled")
        }
        return listOf(Reply(G2Svc.reply(SID), echo.toByteArray(), fw.timings.nativeAck))
    }

    /** The wearer ticks or unticks [uid]: a MULT_ITEMS MODIFY notify with that row (§8 "glasses notifies"). */
    fun tick(uid: Int): Boolean {
        val row = view.value.rows.firstOrNull { it.uid == uid } ?: return false
        val toggled = row.copy(done = !row.done)
        view.update { v -> v.copy(rows = v.rows.map { if (it.uid == uid) toggled else it }) }
        val item = PbWriter().varint(1, uid).varint(3, if (toggled.done) 1 else 0)
        val multi = PbWriter().varint(1, TYPE_MODIFY).varint(2, 1).msg(3, item)
        return push(PbWriter().varint(1, CMD_MULTI).varint(2, fw.nextDeviceMagic()).msg(F_MULTI, multi).toByteArray())
    }

    /** The wearer scrolls past [uid]: EVENT UPDATE_DATA_DOWN (2) or UP (1) with it as pivot. */
    fun scroll(uid: Int, down: Boolean): Boolean {
        val event = PbWriter().varint(1, if (down) 2 else 1).varint(2, uid)
        return push(PbWriter().varint(1, CMD_EVENT).varint(2, fw.nextDeviceMagic()).msg(F_EVENT, event).toByteArray())
    }

    private fun multi(m: List<PbField>) {
        val rows = m.messages(3).map(::row)
        val total = m.int(2) ?: 0
        when (m.int(1)) {
            TYPE_FULL -> {
                if (rows.size > MAX_ROWS) problem("FULL_UPDATE with ${rows.size} rows, the firmware keeps $MAX_ROWS")
                // "index 0 resets" (§8): a first packet replaces the list, later ones append.
                val first = m.messages(3).firstOrNull()?.int(2) ?: 0
                change(rows.take(MAX_ROWS), replace = first == 0 || total == 0)
            }
            TYPE_ADD -> view.update { it.copy(pageAnswers = it.pageAnswers + 1) }
            TYPE_MODIFY -> change(rows, replace = false)
            TYPE_DELETE -> view.update { v -> v.copy(rows = v.rows.filterNot { r -> rows.any { it.uid == r.uid } }) }
            else -> problem("MULT_ITEMS with data type ${m.int(1)}")
        }
    }

    private fun change(rows: List<SimQuickRow>, replace: Boolean) = view.update { v ->
        if (replace) {
            v.copy(rows = rows)
        } else {
            val known = v.rows.associateBy { it.uid }
            v.copy(rows = v.rows.map { r -> rows.firstOrNull { it.uid == r.uid } ?: r } + rows.filter { it.uid !in known })
        }
    }

    private fun row(item: List<PbField>): SimQuickRow {
        val title = item.bytes(5) ?: ByteArray(0)
        val uid = item.int(1) ?: 0
        if (title.size > MAX_TITLE + 1) problem("uid $uid: title of ${title.size} B, the firmware cuts at $MAX_TITLE")
        if (title.isNotEmpty() && title.last() != 0.toByte()) problem("uid $uid: title without the trailing NUL")
        if (uid == 0) problem("a row with uid 0")
        return SimQuickRow(uid, title.decodeToString().trimEnd('\u0000'), (item.varint(3) ?: 0) != 0L)
    }

    private fun problem(p: String) = view.update { it.copy(problems = it.problems + p) }

    companion object {
        const val SID = 12
        private const val CMD_ITEM = 1
        private const val CMD_MULTI = 2
        private const val CMD_EVENT = 3
        private const val F_ITEM = 3
        private const val F_MULTI = 4
        private const val F_EVENT = 5
        private const val TYPE_FULL = 1
        private const val TYPE_ADD = 2
        private const val TYPE_MODIFY = 3
        private const val TYPE_DELETE = 4
        private const val MAX_ROWS = 20
        private const val MAX_TITLE = 200
    }
}
