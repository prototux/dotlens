package net.prototux.nothingeven.device.g2.evenai

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * REPLY packet limits and the answer splitter. Ported from evenapp v1 `python/eveng2/native/even_ai.py`
 * (`REPLY_MAX`, `REPLY_INTERVAL`, `split_utf8`).
 */
object ReplyChunks {
    /**
     * Most UTF-8 bytes of text in one REPLY: the official app drops a longer one ("sendAIReplay text exceeds
     * protocol limit", v1); the firmware's RX struct holds 0x208 bytes (`PROTOCOL_NATIVE.md` §1.2).
     */
    const val MAX_BYTES = 512

    /** Least time between two REPLY packets: the official `EvenAiReplyFlowController` (v1). Unverified by us. */
    val INTERVAL: Duration = 150.milliseconds

    /** Where a piece may end, best first; v1 only takes one in the last two thirds of a piece. */
    private val BREAKS = listOf(". ", "! ", "? ", "; ", ", ", " ")

    /**
     * Pieces of at most [maxBytes] UTF-8 bytes that concatenate back to [text]. A piece ends on a sentence or
     * word break when one is close to the limit, never inside a character; trailing spaces move to the next piece.
     */
    fun split(text: String, maxBytes: Int = MAX_BYTES): List<String> {
        require(maxBytes >= MAX_CODE_POINT_BYTES) { "maxBytes $maxBytes cannot hold every character" }
        val out = mutableListOf<String>()
        var rest = text
        while (rest.isNotEmpty()) {
            val cut = fitting(rest, maxBytes)
            if (cut == rest.length) {
                out += rest
                break
            }
            val piece = rest.substring(0, cut)
            val best = BREAKS.firstNotNullOfOrNull { mark ->
                piece.lastIndexOf(mark).takeIf { it >= maxOf(1, piece.length / 3) }?.let { it + mark.length }
            } ?: cut
            val taken = piece.substring(0, best).trimEnd().ifEmpty { piece }
            out += taken
            rest = rest.substring(taken.length)
        }
        return out.ifEmpty { listOf(text) }
    }

    /** [text] cut to [maxBytes] UTF-8 bytes on a character boundary. */
    fun truncate(text: String, maxBytes: Int = MAX_BYTES): String = text.substring(0, fitting(text, maxBytes))

    /** The longest prefix length (in chars) whose UTF-8 form fits [maxBytes], never splitting a surrogate pair. */
    private fun fitting(s: String, maxBytes: Int): Int {
        var bytes = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val pair = c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()
            val size = when {
                pair -> 4
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                else -> 3
            }
            if (bytes + size > maxBytes) return i
            bytes += size
            i += if (pair) 2 else 1
        }
        return i
    }

    private const val MAX_CODE_POINT_BYTES = 4
}
