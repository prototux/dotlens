package net.prototux.nothingeven.core.sim.navigate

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
import net.prototux.nothingeven.core.sim.string
import net.prototux.nothingeven.core.sim.strings

/**
 * SID 8, the native Navigate, decoded by hand from `navigation.proto` (I13: independent of the driver). Modelled
 * rules, from `PROTOCOL_NATIVE.md` §7:
 * - every phone command is answered with its cmd, its magic and its payload field (errorCode SUCCESS, omitted);
 * - `basic_info_msg` strings are 64-byte slots: longer is a problem;
 * - maps are 4-bit BMPs ("only 4 bit supported"), raw (`compressMode` 0) in our model; the mini map fits its
 *   18 000 B buffer, the overview its 60 000 B, its fragments arrive in order within one session;
 * - guidance or maps before START_UP are a problem (inferred from the names: the official order is START first).
 * The glasses' own requests (menu start, pick, exit, compass) come from [NavigateSim].
 */
internal class NavigationService(private val fw: G2Firmware) {
    val view = MutableStateFlow(NavigateView())

    /** Sends an unsolicited `08-01` frame from the right lens; wired by GlassesSim. */
    var push: (ByteArray) -> Boolean = { false }

    private var overview: Assembly? = null
    private var mini: Assembly? = null

    fun handle(req: Request): List<Reply> {
        val cmd = req.command ?: CMD_HEARTBEAT
        val field = PAYLOAD_FIELD[cmd]
        when (cmd) {
            CMD_HEARTBEAT -> view.update { it.copy(heartbeats = it.heartbeats + 1) }
            CMD_LOCATION_LIST -> req.fields.message(F_LIST)?.let(::locations)
            CMD_LOCATION_NONE -> view.update { it.copy(destinations = emptyList(), favorites = emptyList(), noDestinations = it.noDestinations + 1) }
            CMD_START -> view.update { NavigateView(open = true, destinations = it.destinations, favorites = it.favorites, heartbeats = it.heartbeats, exits = it.exits, problems = it.problems) }
            CMD_ERROR -> req.fields.message(F_EXT)?.let { e -> view.update { it.copy(errors = it.errors + (e.string(2) ?: "")) } }
            CMD_BASIC -> {
                requireOpen("BASIC_INFO")
                req.fields.message(F_INFO)?.let(::basic)
            }
            CMD_MINI_MAP -> {
                requireOpen("MINI_MAP")
                req.fields.message(F_MINI)?.let(::miniMap)
            }
            CMD_MAX_MAP -> {
                requireOpen("MAX_MAP")
                req.fields.message(F_MAX)?.let(::maxMap)
            }
            CMD_RECALCULATING -> view.update { it.copy(recalculations = it.recalculations + 1) }
            CMD_COMPLETE -> view.update { it.copy(arrived = true) }
            CMD_EXIT -> close()
            else -> fw.note(req.peer, "navigation cmd $cmd not modelled")
        }
        val echo = PbWriter().varint(1, cmd)
        req.msgId?.let { echo.varint(2, it) }
        field?.let { echo.msg(it, PbWriter()) }
        return listOf(Reply(G2Svc.reply(SID), echo.toByteArray(), fw.timings.nativeAck))
    }

    /** The wearer opens Navigate from the menu: OS_NOTIFY_MENU_STARTUP_REQUEST_LOCATION_LIST. */
    fun openFromMenu(): Boolean = notify(PbWriter().varint(1, CMD_OS_REQUEST_LIST))

    /** The wearer picks entry [index] of the list: OS_NOTIFY_LOCATION_SELECTED `{8: {1 name, 3 index}}`. */
    fun pick(index: Int): Boolean {
        val name = view.value.destinations.getOrNull(index) ?: return false
        val select = PbWriter().string(1, name).varint(3, index)
        return notify(PbWriter().varint(1, CMD_OS_SELECTED).msg(F_SELECT, select))
    }

    /** The wearer leaves Navigate: OS_NOTIFY_EXIT. */
    fun exit(): Boolean {
        close()
        return notify(PbWriter().varint(1, CMD_OS_EXIT))
    }

    fun compass(index: Int): Boolean = notify(PbWriter().varint(1, CMD_OS_COMPASS).msg(F_COMPASS, PbWriter().varint(1, index)))

    fun linkLost() {
        overview = null
        mini = null
    }

    private fun notify(frame: PbWriter): Boolean {
        // The magic goes after the command; PbReader does not care about field order.
        return push(frame.varint(2, fw.nextDeviceMagic()).toByteArray())
    }

    private fun close() {
        overview = null
        mini = null
        view.update { it.copy(open = false, exits = it.exits + 1) }
    }

    /** Drawn anyway: what the firmware does with it is unknown. */
    private fun requireOpen(what: String) {
        if (!view.value.open) problem("$what before START_UP")
    }

    private fun locations(list: List<PbField>) {
        val names = list.strings(2)
        val icons = varints(list, 3)
        if ((list.int(1) ?: 0) != names.size) problem("listNum ${list.int(1)} for ${names.size} names")
        view.update { it.copy(destinations = names, favorites = names.indices.map { i -> icons.getOrNull(i) == FAVORITE_ICON }) }
    }

    private fun basic(info: List<PbField>) {
        val texts = (2..7).map { info.string(it).orEmpty() }
        texts.filter { it.encodeToByteArray().size > TEXT_BYTES }.forEach { problem("basic_info text over $TEXT_BYTES B: '$it'") }
        val g = SimGuidance(info.int(1) ?: 0, texts[0], texts[1], texts[2], texts[3], texts[4], texts[5], info.int(8) ?: 0)
        view.update { it.copy(guidance = g, guidanceFrames = it.guidanceFrames + 1) }
    }

    private fun miniMap(m: List<PbField>) {
        val total = m.int(1) ?: 0
        if (total > MINI_BUFFER) problem("mini map of $total B, the buffer holds $MINI_BUFFER")
        val done = assemble(mini, m.int(7) ?: 0, m.int(8) ?: 0, total, m.int(2) ?: 0, m.bytes(3)) { mini = it } ?: return
        mini = null
        view.update { it.copy(miniMap = done.toSimMap(m.int(5) ?: 0)) }
    }

    private fun maxMap(m: List<PbField>) {
        val total = m.int(2) ?: 0
        if (total > OVERVIEW_BUFFER) problem("overview map of $total B, the buffer holds $OVERVIEW_BUFFER")
        val done = assemble(overview, m.int(1) ?: 0, m.int(4) ?: 0, total, m.int(3) ?: 0, m.bytes(6)) { overview = it } ?: return
        overview = null
        view.update { it.copy(overview = done.toSimMap(0)) }
    }

    /** Adds a fragment; returns the finished map when [total] bytes have arrived. */
    private fun assemble(
        current: Assembly?,
        session: Int,
        index: Int,
        total: Int,
        compress: Int,
        data: ByteArray?,
        keep: (Assembly) -> Unit,
    ): Assembly? {
        if (compress != COMPRESS_RAW) problem("compressMode $compress is not modelled")
        val a = if (index == 0) Assembly(session, total) else current
        if (a == null || a.session != session || a.next != index) {
            problem("map fragment $index of session $session out of order")
            return null
        }
        a.add(data ?: ByteArray(0))
        if (a.size < total) {
            keep(a)
            return null
        }
        if (a.size > total) problem("map of ${a.size} B, announced $total")
        return a
    }

    private fun Assembly.toSimMap(rotation: Int): SimMap? {
        val bmp = bytes()
        if (bmp.size < BMP_HEADER || bmp[0] != 'B'.code.toByte() || bmp[1] != 'M'.code.toByte()) {
            problem("map is not a BMP")
            return null
        }
        val bits = le16(bmp, 28)
        if (bits != 4) problem("only 4 bit supported, got $bits")
        return SimMap(le32(bmp, 18), kotlin.math.abs(le32(bmp, 22)), bits, bmp.size, rotation, fragments)
    }

    private fun problem(p: String) {
        fw.note(null, "navigation: $p")
        view.update { it.copy(problems = it.problems + p) }
    }

    private class Assembly(val session: Int, val total: Int) {
        private val parts = mutableListOf<ByteArray>()
        var size = 0
            private set
        val next: Int get() = parts.size
        val fragments: Int get() = parts.size

        fun add(b: ByteArray) {
            parts += b
            size += b.size
        }

        fun bytes(): ByteArray = parts.fold(ByteArray(0)) { acc, p -> acc + p }
    }

    companion object {
        const val SID = 8

        private const val CMD_HEARTBEAT = 0
        private const val CMD_OS_REQUEST_LIST = 1
        private const val CMD_LOCATION_LIST = 2
        private const val CMD_LOCATION_NONE = 3
        private const val CMD_OS_SELECTED = 4
        private const val CMD_START = 5
        private const val CMD_ERROR = 6
        private const val CMD_BASIC = 7
        private const val CMD_MINI_MAP = 8
        private const val CMD_MAX_MAP = 9
        private const val CMD_RECALCULATING = 10
        private const val CMD_COMPLETE = 11
        private const val CMD_EXIT = 12
        private const val CMD_OS_EXIT = 13
        private const val CMD_OS_COMPASS = 15

        private const val F_EXT = 3
        private const val F_LIST = 4
        private const val F_INFO = 5
        private const val F_MINI = 6
        private const val F_MAX = 7
        private const val F_SELECT = 8
        private const val F_COMPASS = 10

        /** The payload field each phone command's answer carries (§7 table; inferred except for 5/7). */
        private val PAYLOAD_FIELD = mapOf(
            CMD_LOCATION_LIST to F_LIST, CMD_ERROR to F_EXT, CMD_BASIC to F_INFO, CMD_MINI_MAP to F_MINI, CMD_MAX_MAP to F_MAX,
        )

        private const val TEXT_BYTES = 63
        private const val MINI_BUFFER = 18_000
        private const val OVERVIEW_BUFFER = 60_000
        private const val COMPRESS_RAW = 0
        private const val FAVORITE_ICON = 1
        private const val BMP_HEADER = 54

        private fun le16(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

        private fun le32(b: ByteArray, at: Int) = le16(b, at) or (le16(b, at + 2) shl 16)

        /** A repeated uint32: packed (proto3's default) or one field per value. */
        private fun varints(fields: List<PbField>, number: Int): List<Int> = fields.filter { it.number == number }.flatMap { f ->
            val packed = f.bytes
            if (packed == null) listOf(f.varint.toInt()) else unpack(packed)
        }

        private fun unpack(b: ByteArray): List<Int> {
            val out = mutableListOf<Int>()
            var value = 0L
            var shift = 0
            for (byte in b) {
                value = value or ((byte.toLong() and 0x7F) shl shift)
                if (byte.toInt() and 0x80 == 0) {
                    out += value.toInt()
                    value = 0
                    shift = 0
                } else {
                    shift += 7
                }
            }
            return out
        }
    }
}
