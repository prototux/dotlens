package net.prototux.nothingeven.device.g2.teleprompt

import net.prototux.nothingeven.device.g2.evenai.ReplyChunks

/** One display line of a script and the character offset in the script where it starts. */
internal data class ScriptLine(val text: String, val start: Int)

/**
 * A script laid out for the G2 teleprompter: word-wrapped lines of at most [CHARS_PER_LINE] characters, in pages
 * of [LINES_PER_PAGE]. Wrapping ported from evenapp v1 `python/eveng2/protocol/teleprompter.py` (`wrap`): each
 * source line is a paragraph, an empty one stays an empty line, a word longer than a line gets a line of its own.
 */
internal class TeleprompterLayout private constructor(val lines: List<ScriptLine>) {
    val pageCount: Int get() = (lines.size + LINES_PER_PAGE - 1) / LINES_PER_PAGE

    /** Words per line that has any, for the auto-scroll interval; at least 1. */
    val wordsPerLine: Double
        get() {
            val filled = lines.filter { it.text.isNotBlank() }
            if (filled.isEmpty()) return 1.0
            return (filled.sumOf { WORD.findAll(it.text).count() }.toDouble() / filled.size).coerceAtLeast(1.0)
        }

    fun page(index: Int): List<ScriptLine> = lines.drop(index * LINES_PER_PAGE).take(LINES_PER_PAGE)

    /**
     * `pageText`: the lines joined by `\n` plus a trailing `" \n"`, as the official app sends it; a leading newline
     * shifts every line by one (v1, LIVE). Cut to [MAX_PAGE_BYTES] on a character boundary.
     */
    fun pageText(index: Int): String = ReplyChunks.truncate(page(index).joinToString("\n") { it.text } + " \n", MAX_PAGE_BYTES)

    /** The line showing character [offset]: the last line starting at or before it. */
    fun lineAt(offset: Int): Int {
        var lo = 0
        var hi = lines.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (lines[mid].start <= offset) lo = mid else hi = mid - 1
        }
        return lo
    }

    fun offsetOf(line: Int): Int = lines[line.coerceIn(0, lines.lastIndex)].start

    companion object {
        /**
         * `displayWidth` is a pixel width: the firmware's `LayoutConfigs.visionWidth`, 567 on the 576 px display
         * (v1 LIVE: sending 25 gave three words per line).
         */
        const val DISPLAY_WIDTH = 567

        /** The phone-side wrap that matches [DISPLAY_WIDTH] (v1 `CHARS_PER_LINE`). Unverified for every font. */
        const val CHARS_PER_LINE = 28

        /** Lines visible at once (the firmware's `pageLine`, v1 LIVE), while a page carries [LINES_PER_PAGE]. */
        const val DISPLAY_LINES = 9
        const val LINES_PER_PAGE = 10

        /** v1 cut `pageText` at 1000 B; the firmware's buffer is about 1024 B (`PROTOCOL_NATIVE.md` §4.1 [F]). */
        const val MAX_PAGE_BYTES = 1000

        private val TOKEN = Regex("\\r\\n|\\r|\\n|\\S+")
        private val WORD = Regex("\\S+")

        fun of(text: String, width: Int = CHARS_PER_LINE): TeleprompterLayout {
            val lines = mutableListOf<ScriptLine>()
            var line = StringBuilder()
            var lineStart = 0
            var paragraphHasWords = false
            fun flush() {
                if (line.isNotEmpty()) lines += ScriptLine(line.toString(), lineStart)
                line = StringBuilder()
            }
            for (token in TOKEN.findAll(text)) {
                val word = token.value
                if (word.first() == '\n' || word.first() == '\r') {
                    if (paragraphHasWords) flush() else lines += ScriptLine("", token.range.first)
                    paragraphHasWords = false
                    continue
                }
                paragraphHasWords = true
                when {
                    line.isEmpty() -> lineStart = token.range.first
                    line.length + 1 + word.length <= width -> {
                        line.append(' ')
                    }
                    else -> {
                        flush()
                        lineStart = token.range.first
                    }
                }
                line.append(word)
            }
            flush()
            if (lines.isEmpty()) lines += ScriptLine("", 0)
            return TeleprompterLayout(lines)
        }
    }
}
