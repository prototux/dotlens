package net.prototux.dotlens.core.sim.g1

import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.CharId
import net.prototux.dotlens.core.sim.SimConnection
import net.prototux.dotlens.core.sim.SimPeripheral
import net.prototux.dotlens.core.sim.SimWorld
import net.prototux.dotlens.device.g1.G1Events
import net.prototux.dotlens.device.g1.G1Gatt
import net.prototux.dotlens.device.g1.G1Op
import net.prototux.dotlens.device.g1.G1Screen

/** What one simulated G1 arm shows and was told. */
data class G1ArmView(
    /** The id of what is on the lens; 0 at rest. */
    val screen: Int = 0,
    /** What that screen says; null at rest. */
    val text: String? = null,
    /** Translate's second text: what was heard. */
    val heard: String? = null,
    val mic: Boolean = false,
    val notifications: List<String> = emptyList(),
    val removed: List<Long> = emptyList(),
    val whitelist: String? = null,
    val silent: Boolean = false,
    /** The last value of each setting, by its command and sub-command. */
    val settings: Map<Int, List<Int>> = emptyMap(),
    /** The four quick notes: title and body. */
    val notes: Map<Int, Pair<String, String>> = emptyMap(),
    /** The last content of each part of the dashboard, by its sub-command. */
    val dashboard: Map<Int, List<ByteArray>> = emptyMap(),
    /** Navigation's maps by sub-command, once complete. */
    val maps: Map<Int, ByteArray> = emptyMap(),
    val heartbeats: Int = 0,
    val initialised: Boolean = false,
)

/**
 * One arm, as the protocol notes of G1_Extended describe the firmware 1.6.6: with its habit of answering "ok" to what
 * it drops. Built from the same notes as the driver, so it cannot tell whether they are right.
 */
class G1ArmSim internal constructor(world: SimWorld, addr: BdAddr, val lens: Lens, override val name: String) :
    SimPeripheral(world, addr) {
    override val characteristics: Set<CharId> = setOf(G1Gatt.WRITE, G1Gatt.NOTIFY)

    private val state = MutableStateFlow(G1ArmView())
    val view: StateFlow<G1ArmView> = state.asStateFlow()

    /** Every text drawn, in order. */
    private val shown = MutableStateFlow<List<String>>(emptyList())
    val screens: StateFlow<List<String>> = shown.asStateFlow()

    /** Frames the real glasses would drop, crash on, or take as a command from their makers. */
    private val bad = MutableStateFlow<List<String>>(emptyList())
    val violations: StateFlow<List<String>> = bad.asStateFlow()

    /** False: a firmware that answers nothing but heartbeats. */
    var answers: Boolean = true

    /** The recordings by id. */
    val recordings = sortedMapOf<Int, ByteArray>()
    private val parts = HashMap<Int, ByteArray>()

    override fun onDisconnected(conn: SimConnection) {
        parts.clear()
        state.update { it.copy(mic = false, initialised = false) }
    }

    override fun onWrite(conn: SimConnection, ch: CharId, data: ByteArray) {
        fun at(i: Int) = if (i < data.size) data[i].toInt() and 0xFF else 0
        val op = at(0)
        if (!sane(data, op)) return
        when (op) {
            G1Op.HEARTBEAT -> {
                state.update { it.copy(heartbeats = it.heartbeats + 1) }
                return reply(conn, data)
            }
            G1Op.DEVICE_INFO -> return reply(conn, bytes(op, 0, BATTERY, 0, 0xEF, 0x80, 25, 1, 6, 6, 1, 6, 5) + ByteArray(8))
        }
        if (!answers) return
        when (op) {
            G1Op.INIT -> state.update { it.copy(initialised = true) }
            G1Op.EXIT -> home()
            G1Op.TEXT -> collect(op, data, 9, at(2), at(3), last = data.size) { b ->
                val opening = state.value.screen != G1Screen.Text.id
                if (b.size > MAX_TEXT) violation("a text of ${b.size} B")
                // The message that opens the screen is not drawn.
                if (open(G1Screen.Text)) draw(if (opening) "" else b.decodeToString())
            }
            G1Op.NOTIFICATION -> collect(op, data, 4, at(2), at(3), last = data.size) { b -> state.update { it.copy(notifications = it.notifications + b.decodeToString()) } }
            G1Op.NOTIFICATION_GONE -> return state.update { it.copy(removed = it.removed + (1..4).fold(0L) { v, i -> (v shl 8) or at(i).toLong() }) }
            G1Op.WHITELIST -> collect(op, data, 3, at(1), at(2), last = data.size) { b -> state.update { it.copy(whitelist = b.decodeToString()) } }
            G1Op.MIC -> {
                if (at(1) == 1 && state.value.screen in NO_MIC) return reply(conn, bytes(op, G1Op.ACK_FAIL, at(1)))
                state.update { it.copy(mic = at(1) == 1) }
                return reply(conn, bytes(op, G1Op.ACK_OK, at(1)))
            }
            G1Op.SILENT -> {
                state.update { it.copy(silent = at(1) == SILENT) }
                if (at(1) == SILENT) home()
            }
            G1Op.BRIGHTNESS, G1Op.HEAD_UP_ANGLE, G1Op.WEAR_DETECTION, G1Op.NOTIFICATION_DISPLAY -> set(op, data.drop(1))
            G1Op.GET_BRIGHTNESS -> return reply(conn, answer(op, G1Op.BRIGHTNESS, listOf(21, 0)))
            G1Op.GET_HEAD_UP_ANGLE -> return reply(conn, answer(op, G1Op.HEAD_UP_ANGLE, listOf(20, 3)))
            G1Op.GET_WEAR_DETECTION -> return reply(conn, answer(op, G1Op.WEAR_DETECTION, listOf(1)))
            G1Op.GET_DISPLAY -> return reply(conn, bytes(op, G1Op.ACK_OK) + bytesOf(state.value.settings[key(G1Op.SETTING, 2)]?.drop(1) ?: listOf(4, 2)))
            G1Op.GET_SETTING -> return reply(conn, answer(op, key(G1Op.SETTING, at(1)), listOf(0), extra = G1Op.ACK_OK))
            G1Op.GET_MODE -> return reply(conn, bytes(op, 0x69, if (state.value.silent) SILENT else NORMAL, G1Events.WORN))
            G1Op.GET_SCREEN -> return reply(conn, data + state.value.screen.toByte())
            G1Op.SETTING, G1Op.HEAD_ZERO, G1Op.LANGUAGE -> {
                set(key(op, at(4)), data.drop(5))
                return reply(conn, if (op == G1Op.LANGUAGE) data else framed(op, at(3), at(4), G1Op.ACK_OK))
            }
            G1Op.HEAD_UP_ACTION -> {
                if (at(4) == 3) set(op, data.drop(5))
                return reply(conn, framed(op, at(3), at(4), state.value.settings[op]?.first() ?: 0))
            }
            G1Op.DASHBOARD -> {
                dashboard(data, at(4))
                return reply(conn, data.copyOf(minOf(data.size, 9)))
            }
            G1Op.DASHBOARD_REFRESH -> return reply(conn, data)
            G1Op.NOTES -> return notes(conn, data)
            G1Op.AI -> return ai(conn, data)
            G1Op.AI_ALIVE -> return reply(conn, framed(op, at(3), at(4), if (state.value.screen == G1Screen.EvenAi.id) G1Op.ACK_OK else G1Op.ACK_FAIL))
            G1Op.TELEPROMPTER -> return teleprompter(conn, data)
            G1Op.TRANSLATE_STATE -> {}
            G1Op.HEARD, G1Op.TRANSLATED -> collect(op, data, 7, at(2), at(3), last = data.size) { b ->
                val ok = if (op == G1Op.HEARD) open(G1Screen.Translation) else state.value.screen == G1Screen.Translation.id
                if (ok && op == G1Op.HEARD) state.update { it.copy(heard = b.decodeToString()) } else if (ok) draw(b.decodeToString())
            }
            G1Op.TRANSCRIBE -> {
                if (at(4) == 1) {
                    if (at(5) == 1) open(G1Screen.Transcription) else if (at(5) == 0) home()
                    return reply(conn, framed(op, at(3), 1, G1Op.ACK_OK))
                }
                collect(op, data, 12, at(5), at(7) - 1, last = data.size) { b -> if (state.value.screen == G1Screen.Transcription.id) draw(b.decodeToString()) }
                return reply(conn, data.copyOf(9) + G1Op.ACK_OK.toByte())
            }
            G1Op.TRANSCRIBE_ALIVE ->
                return reply(conn, framed(op, at(3), at(4), if (state.value.screen == G1Screen.Transcription.id) G1Op.ACK_OK else G1Op.ACK_FAIL))
            G1Op.NAVIGATION -> return navigation(conn, data)
            G1Op.CANNOT_START -> set(op, data.drop(4))
            else -> violation("unknown command ${op.toString(16)}")
        }
        reply(conn, bytes(op, G1Op.ACK_OK))
    }

    private fun sane(data: ByteArray, op: Int): Boolean {
        val text = data.takeWhile { it != 0.toByte() }.toByteArray().decodeToString()
        val problem = when {
            data.size > MAX_FRAME -> "a frame of ${data.size} B"
            op in FORBIDDEN -> "command ${op.toString(16)}"
            DEBUG.containsMatchIn(text) -> "a debug command in a text"
            op in FRAMED && (data[1].toInt() and 0xFF) or ((data[2].toInt() and 0xFF) shl 8) != data.size -> "a wrong length in ${op.toString(16)}"
            op == G1Op.MIC && lens == Lens.Left && data[1] == 1.toByte() -> "the left arm's microphone"
            else -> return true
        }
        violation(problem)
        return false
    }

    private fun ai(conn: SimConnection, data: ByteArray) {
        fun at(i: Int) = data[i].toInt() and 0xFF
        when (at(4)) {
            1 -> {
                if (at(5) == 1) open(G1Screen.EvenAi) else if (at(5) == 0) home()
                return reply(conn, framed(G1Op.AI, at(3), 1, G1Op.ACK_OK))
            }
            3 -> collect(G1Op.AI, data, 12, at(5), at(7) - 1, last = data.size) { b -> if (state.value.screen == G1Screen.EvenAi.id) draw(b.decodeToString()) }
            4 -> if (state.value.screen == G1Screen.EvenAi.id) draw(data.copyOfRange(10, data.size).decodeToString())
        }
        reply(conn, data.copyOf(9) + G1Op.ACK_OK.toByte())
    }

    private fun teleprompter(conn: SimConnection, data: ByteArray) {
        fun at(i: Int) = data[i].toInt() and 0xFF
        val header = if (at(4) == 7 || at(4) == 3 || at(4) == 1) 12 else return reply(conn, data).also { home() }
        val end = if (at(7) == at(5)) data.size - 8 else data.size
        collect(G1Op.TELEPROMPTER, data, header, at(5), at(7) - 1, last = end) { b ->
            val ok = if (at(4) == 1) open(G1Screen.Teleprompter) else state.value.screen == G1Screen.Teleprompter.id
            if (ok) draw(b.decodeToString())
        }
        // The right arm answers only what it draws.
        if (lens == Lens.Left || state.value.screen == G1Screen.Teleprompter.id) reply(conn, data.copyOf(9) + 0)
    }

    private fun navigation(conn: SimConnection, data: ByteArray) {
        fun at(i: Int) = data[i].toInt() and 0xFF
        val open = state.value.screen == G1Screen.Navigation.id
        when (at(4)) {
            0 -> open(G1Screen.Navigation)
            1 -> if (open) draw(data.copyOfRange(10, data.size).decodeToString().replace('\u0000', '|'), "${at(5)}|")
            2, 3 -> {
                collect(G1Op.NAVIGATION, data, if (at(4) == 3) 10 else 9, at(5), at(7) - 1, last = data.size) { b -> state.update { it.copy(maps = it.maps + (at(4) to b)) } }
                if (at(5) != at(7)) return
            }
            4 -> return reply(conn, framed(G1Op.NAVIGATION, at(3), 4, if (open) 1 else 0))
            5 -> {
                home()
                return reply(conn, framed(G1Op.NAVIGATION, at(3), 5, 1))
            }
            6 -> if (open) draw(data.copyOfRange(6, data.size - 1).decodeToString())
        }
        reply(conn, framed(G1Op.NAVIGATION, at(3), at(4), 0))
    }

    private fun dashboard(data: ByteArray, sub: Int) {
        fun at(i: Int) = data[i].toInt() and 0xFF
        fun store(b: ByteArray) = state.update { it.copy(dashboard = it.dashboard + (sub to it.dashboard[sub].orEmpty() + b)) }
        if (sub == 1 || sub == 6) store(data.copyOfRange(5, data.size))
        else collect(G1Op.DASHBOARD, data, 9, at(5), at(7) - 1, last = data.size, done = ::store)
    }

    private fun notes(conn: SimConnection, data: ByteArray) {
        fun at(i: Int) = data[i].toInt() and 0xFF
        when (at(4)) {
            1 -> if (lens == Lens.Right) reply(conn, listed(G1Op.NOTES))
            2 -> if (lens == Lens.Right) recordings[at(5)]?.let { audio ->
                val chunks = audio.toList().chunked(AUDIO_CHUNK)
                notifyAfter(
                    conn, G1Gatt.NOTIFY,
                    chunks.mapIndexed { i, c -> bytes(G1Op.NOTES, c.size + 10, 0, i, 2, chunks.size, 0, i + 1, 0, at(5)) + c.toByteArray() }, LATENCY,
                )
            }
            3 -> {
                if (at(7) == 1) parts.remove(G1Op.NOTES)
                val b = (parts[G1Op.NOTES] ?: ByteArray(0)) + data.copyOfRange(9, data.size)
                parts[G1Op.NOTES] = b
                noteOf(b)?.let { n -> state.update { it.copy(notes = it.notes + (at(5) to n)) } }
                reply(conn, data.copyOf(9) + 0)
            }
            4 -> {
                if (lens == Lens.Right) if (at(5) > 4) recordings.clear() else recordings.remove(at(5))
                reply(conn, framed(G1Op.NOTES, at(3), 4, 0))
            }
            7 -> {
                open(G1Screen.QuickNote)
                reply(conn, framed(G1Op.NOTES, at(3), 7, 0))
            }
            8 -> {
                if (at(9) == 1) home() else if (state.value.screen == G1Screen.QuickNote.id) draw(data.copyOfRange(11, data.size).decodeToString())
                reply(conn, data.copyOf(5) + ByteArray(5))
            }
            9 -> reply(conn, bytes(G1Op.NOTES, 7, 0, at(3), 9, 0, at(5)))
        }
    }

    /** Null until all of it is there: `id, mode, length, body, length u16, title`. */
    private fun noteOf(b: ByteArray): Pair<String, String>? {
        fun at(i: Int) = b[i].toInt() and 0xFF
        val body = at(2)
        val titleAt = 3 + maxOf(1, body)
        if (b.size < titleAt + 3) return null
        val title = at(titleAt) or (at(titleAt + 1) shl 8)
        if (b.size < titleAt + 2 + maxOf(1, title)) return null
        return b.copyOfRange(titleAt + 2, titleAt + 2 + title).decodeToString() to b.copyOfRange(3, 3 + body).decodeToString()
    }

    private fun listed(op: Int): ByteArray {
        val records = recordings.map { (id, audio) -> bytes(id) + le32(RECORDED_AT + id) + le32(crc32(audio)) }.fold(ByteArray(0), ByteArray::plus)
        return bytes(op, 6 + records.size, 0, 9, 1, recordings.size) + records
    }

    /** False when another app is up: the request is dropped, not refused. */
    private fun open(s: G1Screen): Boolean {
        if (state.value.silent || state.value.screen !in setOf(0, 1, s.id)) return false
        if (state.value.screen != s.id) state.update { it.copy(screen = s.id, text = "") }
        return true
    }

    private fun draw(text: String, prefix: String = "") {
        state.update { it.copy(text = prefix + text) }
        shown.update { it + (prefix + text) }
    }

    private fun collect(op: Int, data: ByteArray, header: Int, total: Int, index: Int, last: Int, done: (ByteArray) -> Unit) {
        val all = (if (index == 0) ByteArray(0) else parts[op] ?: ByteArray(0)) + data.copyOfRange(header, last)
        parts[op] = all
        if (index == total - 1) done(all)
    }

    private fun set(key: Int, values: List<Byte>) = state.update { it.copy(settings = it.settings + (key to values.map { b -> b.toInt() and 0xFF })) }
    private fun answer(op: Int, key: Int, otherwise: List<Int>, extra: Int? = null): ByteArray {
        val values = state.value.settings[key] ?: otherwise
        return bytes(op, 0x68) + (extra?.let { bytes(it) } ?: ByteArray(0)) + bytesOf(values)
    }

    private fun violation(what: String) = bad.update { it + "$lens: $what" }

    private fun reply(conn: SimConnection, bytes: ByteArray) {
        if (!answers && bytes[0].toInt() != G1Op.HEARTBEAT) return
        notifyAfter(conn, G1Gatt.NOTIFY, listOf(bytes), LATENCY)
    }

    suspend fun event(code: Int, vararg data: Int) = push(bytes(G1Op.EVENT, code) + bytesOf(data.toList()))

    /** The wearer has recorded [audio] into place [id]. */
    suspend fun record(id: Int, audio: ByteArray) {
        recordings[id] = audio
        push(listed(G1Op.NEW_RECORDING))
    }

    /** One audio packet, sent only while the microphone is on. */
    suspend fun audio(seq: Int) {
        if (state.value.mic) push(bytes(G1Op.AUDIO, seq) + ByteArray(AUDIO_BYTES) { seq.toByte() })
    }

    private suspend fun push(bytes: ByteArray) = env.locked { connections.forEach { it.deliver(G1Gatt.NOTIFY, bytes) } }

    /** The glasses open [s] by themselves. */
    internal fun openByItself(s: G1Screen) = state.update { it.copy(screen = s.id, text = "") }

    /** The glasses leave the current screen. */
    internal fun home() = state.update { it.copy(screen = 0, text = null, heard = null) }

    companion object {
        /** The key of a setting with a sub-command in [G1ArmView.settings]. */
        fun key(op: Int, sub: Int) = op or (sub shl 8)

        fun crc32(data: ByteArray): Long {
            var crc = 0xFFFFFFFFL
            for (b in data) {
                crc = crc xor (b.toLong() and 0xFF)
                repeat(8) { crc = if (crc and 1L != 0L) (crc shr 1) xor 0xEDB88320L else crc shr 1 }
            }
            return crc xor 0xFFFFFFFFL
        }

        private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        private fun bytesOf(v: List<Int>) = ByteArray(v.size) { v[it].toByte() }
        private fun le32(v: Long) = ByteArray(4) { (v shr (8 * it)).toByte() }
        private fun framed(op: Int, seq: Int, sub: Int, value: Int) = bytes(op, 6, 0, seq, sub, value)

        private val LATENCY = 30.milliseconds
        private const val MAX_FRAME = 248
        private const val MAX_TEXT = 402
        private const val AUDIO_BYTES = 200
        private const val AUDIO_CHUNK = 190
        private const val BATTERY = 77
        private const val SILENT = 0x0C
        private const val NORMAL = 0x0A
        private const val RECORDED_AT = 1_700_000_000L
        private val NO_MIC = setOf(G1Screen.Dashboard.id, G1Screen.Text.id, G1Screen.Translation.id)
        private val FORBIDDEN = setOf(0x13, 0x17, 0x19, 0x23, 0x47, 0x4A)
        private val DEBUG = Regex("#(?:[1-5]|cmd)@")
        private val FRAMED = setOf(
            G1Op.DASHBOARD, G1Op.HEAD_UP_ACTION, G1Op.TELEPROMPTER, G1Op.NAVIGATION, G1Op.HEAD_ZERO, G1Op.NOTES, G1Op.DASHBOARD_REFRESH, G1Op.HEARTBEAT,
            G1Op.SETTING, G1Op.GET_SCREEN, G1Op.LANGUAGE, G1Op.CANNOT_START, G1Op.TRANSCRIBE, G1Op.TRANSCRIBE_ALIVE, G1Op.AI, G1Op.AI_ALIVE,
        )
    }
}

/** A pair of G1. The addresses are locally administered fakes. */
class G1Sim(world: SimWorld) {
    val left = G1ArmSim(world, BdAddr.of("02:00:00:00:01:01"), Lens.Left, "Even G1_45_L_SIM001")
    val right = G1ArmSim(world, BdAddr.of("02:00:00:00:01:02"), Lens.Right, "Even G1_45_R_SIM001")

    val violations: List<String> get() = left.violations.value + right.violations.value

    init {
        world.register(left)
        world.register(right)
    }

    /** Touches the left or right touch bar once. */
    suspend fun tap(lens: Lens) = (if (lens == Lens.Left) left else right).event(G1Events.TAP)

    /** Closes what is on the lens; at rest it is the shortcut. */
    suspend fun doubleTap() {
        val shown = right.view.value.screen != 0
        left.home()
        right.home()
        left.event(if (shown) G1Events.CLOSED else G1Events.SHORTCUT)
        right.event(if (shown) G1Events.CLOSED else G1Events.SHORTCUT)
    }

    /** The dashboard comes up, as when the wearer looks up. */
    fun lookUp() {
        left.openByItself(G1Screen.Dashboard)
        right.openByItself(G1Screen.Dashboard)
    }

    /** Holds the left touch bar; both arms report it. */
    suspend fun holdForAi() {
        left.openByItself(G1Screen.EvenAi)
        right.openByItself(G1Screen.EvenAi)
        left.event(G1Events.AI_START)
        right.event(G1Events.AI_START)
    }

    suspend fun releaseAi() = left.event(G1Events.AI_RELEASED)
}
