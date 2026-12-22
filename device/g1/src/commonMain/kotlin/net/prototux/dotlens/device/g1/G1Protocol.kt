package net.prototux.dotlens.device.g1

import kotlin.uuid.Uuid
import net.prototux.dotlens.core.link.CharId

/** The G1 speaks the Nordic UART service on each arm. */
object G1Gatt {
    private val SERVICE = Uuid.parse("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    val WRITE = CharId(SERVICE, Uuid.parse("6e400002-b5a3-f393-e0a9-e50e24dcca9e"))
    val NOTIFY = CharId(SERVICE, Uuid.parse("6e400003-b5a3-f393-e0a9-e50e24dcca9e"))
}

/**
 * Command bytes, as the official G1 app 1.6.5 sends them and the firmware 1.6.6 reads them. Facts from the protocol
 * notes of G1_Extended (`docs/protocol`), EvenDemoApp and Fahrplan; see docs/provenance.md. Not run on a G1 by us.
 */
object G1Op {
    const val BRIGHTNESS = 0x01
    const val SILENT = 0x03
    const val WHITELIST = 0x04
    const val DASHBOARD = 0x06
    const val HEAD_UP_ACTION = 0x08
    const val TELEPROMPTER = 0x09
    const val NAVIGATION = 0x0A
    const val HEAD_UP_ANGLE = 0x0B
    const val TRANSLATED = 0x0D
    const val MIC = 0x0E
    const val HEARD = 0x0F
    const val HEAD_ZERO = 0x10
    const val EXIT = 0x18
    const val TRANSLATE_STATE = 0x1C
    const val NOTES = 0x1E
    const val NEW_RECORDING = 0x21
    const val DASHBOARD_REFRESH = 0x22
    const val HEARTBEAT = 0x25
    const val SETTING = 0x26
    const val WEAR_DETECTION = 0x27
    const val GET_BRIGHTNESS = 0x29
    const val GET_MODE = 0x2B
    const val DEVICE_INFO = 0x2C
    const val GET_HEAD_UP_ANGLE = 0x32
    const val GET_SCREEN = 0x39
    const val GET_WEAR_DETECTION = 0x3A
    const val GET_DISPLAY = 0x3B
    const val LANGUAGE = 0x3D
    const val GET_SETTING = 0x3F
    const val NOTIFICATION = 0x4B
    const val NOTIFICATION_GONE = 0x4C
    const val INIT = 0x4D
    const val TEXT = 0x4E
    const val NOTIFICATION_DISPLAY = 0x4F
    const val CANNOT_START = 0x51
    const val TRANSCRIBE = 0x52
    const val TRANSCRIBE_ALIVE = 0x53
    const val AI = 0x54
    const val AI_ALIVE = 0x55

    /** Unsolicited: microphone audio, log lines, touch and state events. */
    const val AUDIO = 0xF1
    const val LOG = 0xF4
    const val EVENT = 0xF5

    const val ACK_OK = 0xC9
    const val ACK_FAIL = 0xCA
}

/** What each arm says it is showing (reply to [G1Op.GET_SCREEN]). */
enum class G1Screen(val id: Int, val label: String) {
    Dashboard(0x06, "the dashboard"),
    Teleprompter(0x09, "the teleprompter"),
    Navigation(0x0A, "navigation"),
    Translation(0x0B, "Translate"),
    QuickNote(0x0C, "a note being dictated"),
    Text(0x10, "a text"),
    Transcription(0x13, "Transcribe"),
    EvenAi(0x14, "Even AI"),
}

/** Builds the frames. Counters are the caller's. */
object G1Frames {
    /** The largest write that fits the MTU we ask for; the firmware drops anything over 256 B without a word. */
    const val MAX_FRAME = 248

    fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    fun le16(v: Int) = bytes(v and 0xFF, (v shr 8) and 0xFF)

    /** `op, length u16, seq, sub, payload`: the shape of every newer command. */
    fun framed(op: Int, seq: Int, sub: Int, payload: ByteArray = ByteArray(0)): ByteArray =
        bytes(op) + le16(FRAME_HEADER + payload.size) + bytes(seq, sub) + payload

    /** [data] in numbered parts, `total u16, index u16 from 1, [extra], part`. [seq] is asked once per part. */
    fun parts(op: Int, sub: Int, data: ByteArray, size: Int, extra: ByteArray = ByteArray(0), seq: () -> Int): List<ByteArray> {
        val chunks = chunks(data, size)
        return chunks.mapIndexed { i, c -> framed(op, seq(), sub, le16(chunks.size) + le16(i + 1) + extra + c) }
    }

    fun chunks(data: ByteArray, size: Int): List<ByteArray> =
        if (data.isEmpty()) listOf(data) else List((data.size + size - 1) / size) { data.copyOfRange(it * size, minOf(data.size, (it + 1) * size)) }

    /** As [chunks], never inside a character: the firmware draws half a UTF-8 sequence as another letter. */
    fun textChunks(data: ByteArray, size: Int): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        var at = 0
        while (at < data.size) {
            var end = minOf(data.size, at + size)
            while (end < data.size && end > at + 1 && (data[end].toInt() and 0xC0) == 0x80) end--
            out += data.copyOfRange(at, end)
            at = end
        }
        return out.ifEmpty { listOf(data) }
    }

    fun heartbeat(seq: Int) = framed(G1Op.HEARTBEAT, seq, 0x04, bytes(seq))

    /** Without it, or an MTU over 99, an arm answers nothing after a connect. */
    fun init() = bytes(G1Op.INIT, 0xFB)

    fun deviceInfo() = bytes(G1Op.DEVICE_INFO, 0x01)
    fun exit() = bytes(G1Op.EXIT)
    fun mic(on: Boolean) = bytes(G1Op.MIC, if (on) 1 else 0)
    fun whichScreen(seq: Int) = framed(G1Op.GET_SCREEN, seq, 0x01)

    fun notification(json: String): List<ByteArray> =
        chunks(json.encodeToByteArray(), JSON_CHUNK).let { cs -> cs.mapIndexed { i, c -> bytes(G1Op.NOTIFICATION, 0, cs.size, i) + c } }

    fun whitelist(json: String): List<ByteArray> =
        chunks(json.encodeToByteArray(), JSON_CHUNK).let { cs -> cs.mapIndexed { i, c -> bytes(G1Op.WHITELIST, cs.size, i) + c } }

    private const val FRAME_HEADER = 5
    private const val JSON_CHUNK = 176
}

/** Reads replies: which request one belongs to and whether it says yes. */
internal object G1Replies {
    /** Commands whose reply echoes the request's counter in byte 3. */
    private val SEQUENCED = setOf(
        G1Op.DASHBOARD, G1Op.NAVIGATION, G1Op.HEAD_ZERO, G1Op.SETTING, G1Op.GET_SCREEN, G1Op.LANGUAGE, G1Op.TRANSCRIBE, G1Op.AI_ALIVE,
    )

    /** The recordings list and download carry the glasses' own counter. */
    private const val FIRST_SEQUENCED_NOTE = 3

    /** The same for a request and its reply. */
    fun key(b: ByteArray): Int {
        // A busy arm answers the exit command with 0 in its place.
        val op = b.at(0).let { if (it == 0) G1Op.EXIT else it }
        return when {
            op == G1Op.NOTES -> op or (b.at(4) shl 8) or (if (b.at(4) >= FIRST_SEQUENCED_NOTE) b.at(3) shl 16 else 0)
            op in SEQUENCED -> op or (b.at(3) shl 16)
            else -> op
        }
    }

    fun accepted(r: G1Inbound): Boolean = when (r.command) {
        G1Op.EXIT, 0 -> r[1] == G1Op.ACK_OK
        G1Op.NAVIGATION -> r[5] == if (r[4] == NAVIGATION_EXIT) 1 else 0
        G1Op.TELEPROMPTER -> r[4] !in TELEPROMPTER_TEXT || r[9] == 0
        G1Op.NOTES -> r[if (r[4] == NOTE_TEXT) 9 else 5] == 0
        G1Op.SETTING, G1Op.HEAD_ZERO, G1Op.TRANSCRIBE_ALIVE, G1Op.AI_ALIVE -> r[5] == G1Op.ACK_OK
        G1Op.TRANSCRIBE -> r[if (r[4] == 1) 5 else 9] == G1Op.ACK_OK
        G1Op.AI -> r[if (r[4] == 1) 5 else 9] != G1Op.ACK_FAIL
        // These only echo the request.
        G1Op.DASHBOARD, G1Op.DASHBOARD_REFRESH, G1Op.HEARTBEAT, G1Op.LANGUAGE, G1Op.GET_SCREEN -> true
        else -> r[1] != G1Op.ACK_FAIL
    }

    private const val NAVIGATION_EXIT = 5
    private const val NOTE_TEXT = 3
    private val TELEPROMPTER_TEXT = setOf(1, 3, 7)

    private fun ByteArray.at(i: Int): Int = if (i < size) this[i].toInt() and 0xFF else 0
}

/** The second byte of an [G1Op.EVENT] message (firmware 1.6.6). */
object G1Events {
    /** The glasses closed what they showed: a double tap, but also taken off, put away or silenced. */
    const val CLOSED = 0x00
    const val TAP = 0x01
    const val HEAD_UP = 0x02
    const val HEAD_DOWN = 0x03
    const val SILENT_ON = 0x04
    const val SILENT_OFF = 0x05
    const val WORN = 0x06
    const val NOT_WORN = 0x07
    const val CASE_OPEN = 0x08
    const val CHARGING = 0x09
    const val BATTERY = 0x0A
    const val CASE_CLOSED = 0x0B
    const val CASE_CHARGING = 0x0E
    const val CASE_BATTERY = 0x0F
    const val ARMS_LINKED = 0x11
    const val AUTO_BRIGHTNESS = 0x12
    const val AI_START = 0x17
    const val AI_RELEASED = 0x18
    const val DASHBOARD_OPEN = 0x1E
    const val DASHBOARD_CLOSED = 0x1F

    /** A double tap on the idle lens while the shortcut is one the phone has to start. */
    const val SHORTCUT = 0x20
}
