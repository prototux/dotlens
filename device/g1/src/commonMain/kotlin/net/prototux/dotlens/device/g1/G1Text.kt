package net.prototux.dotlens.device.g1

/**
 * Makes text safe to send. The firmware looks for its debug commands (`#1@` to `#5@`, `#cmd@…`) anywhere in any
 * frame, and those can unpair the glasses or erase their flash, so a message from a stranger must never carry one.
 */
object G1Text {
    private val COMMAND = Regex("#(?=(?:[1-5]|cmd)@)")

    /** Command sequences broken up with a space; characters the glasses cannot draw replaced or dropped. */
    fun clean(text: String): String {
        val out = StringBuilder(text.length)
        for (c in text) when {
            c == '\n' -> out.append(c)
            c == '\t' || c in SPACES -> out.append(' ')
            c == 'œ' -> out.append("oe")
            c == 'Œ' -> out.append("OE")
            c == 'µ' -> out.append('u')
            // Control characters, and everything past U+FFFF (emoji): the firmware skips them.
            c < ' ' || c in '\u007f'..'\u00a0' || c.isSurrogate() || c in INVISIBLE -> {}
            else -> out.append(c)
        }
        return out.replace(COMMAND, "# ")
    }

    /** One line, cut to [max] bytes on a character. */
    fun field(text: String, max: Int): ByteArray {
        val bytes = clean(text).replace('\n', ' ').trim().encodeToByteArray()
        return if (bytes.size <= max) bytes else G1Frames.textChunks(bytes, max).first()
    }

    /** For the small label font (times, distances), which stops the firmware on a character it lacks. */
    fun label(text: String, max: Int): ByteArray =
        clean(text).map { if (it.code in ' '.code..'~'.code) it else ' ' }.joinToString("").trim().take(max).encodeToByteArray()

    private const val SPACES = "\u00a0\u2007\u2009\u200a\u202f\u3000"
    private const val INVISIBLE = "\u200b\u200c\u200d\u2060\ufeff\ufe0f"
}

/** The last look at every frame before it is written, whoever built it. */
internal object G1Guard {
    private val SEQUENCE = Regex("#(?:[1-5]|cmd)@")

    /** Why [frame] must not be sent, or null. */
    fun refusal(frame: ByteArray): String? {
        if (frame.isEmpty() || frame.size > G1Frames.MAX_FRAME) return "a frame of ${frame.size} B"
        val op = frame[0].toInt() and 0xFF
        val sub = if (frame.size > 4) frame[4].toInt() and 0xFF else -1
        // The firmware reads a frame as text up to its first zero byte.
        val text = frame.takeWhile { it != 0.toByte() }.map { (it.toInt() and 0xFF).toChar() }.joinToString("")
        return when {
            op == UPGRADE || op == UPDATE_FLAGS -> "it starts a firmware update"
            op == UNPAIR || op == SERIAL || op == RADIO -> "it changes the glasses' pairing or factory data"
            op == G1Op.SETTING && (sub == RESET || sub == FACTORY_LUMINANCE) -> "it resets the glasses or rewrites factory data"
            op == '#'.code || SEQUENCE.containsMatchIn(text) -> "it holds a firmware debug command"
            else -> null
        }
    }

    private const val SERIAL = 0x13
    private const val UPGRADE = 0x17
    private const val RADIO = 0x19
    private const val UNPAIR = 0x47
    private const val UPDATE_FLAGS = 0x4A
    private const val RESET = 0x01
    private const val FACTORY_LUMINANCE = 0x04
}
