package net.prototux.dotlens.device.g1

/** One line as the glasses show it; [start] is where it begins in the text it came from. */
data class G1Line(val text: String, val start: Int)

/**
 * Breaks text into lines ourselves: the firmware breaks in the middle of a word and drops what does not fit. The
 * widths are our own overestimates (the firmware's glyph table has no licence we can ship): a line may end early
 * but should not be broken again. Unverified on hardware.
 */
object G1Layout {
    const val LINES = 5

    /** Even AI, text and the teleprompter. */
    const val WIDTH = 472

    /** Translate and Transcribe. */
    const val CAPTION_WIDTH = 453

    /** Over 402 B in one text the firmware of 2024-11 writes past its buffer and crashes. */
    const val MAX_TEXT = 400

    /** Keeps a part of any screen under [G1Frames.MAX_FRAME] with its header and trailer. */
    private const val MAX_PART = 220
    private const val FIRST_PART_LINES = 3

    /** At least one page, each up to [LINES] lines and [MAX_TEXT] bytes. */
    fun pages(text: String): List<String> {
        val out = mutableListOf<String>()
        var page = ""
        var count = 0
        for (l in lines(text)) {
            val line = l.text + "\n"
            if (count == LINES || (page + line).encodeToByteArray().size > MAX_TEXT) {
                out += page
                page = ""
                count = 0
            }
            page += line
            count++
        }
        if (page.isNotEmpty()) out += page
        return out.ifEmpty { listOf(" ") }
    }

    /** A screen's lines as the firmware takes them: three and the rest, or one by one when they are long. */
    fun parts(lines: List<String>): List<String> {
        fun join(l: List<String>) = l.joinToString("") { "$it\n" }
        if (lines.size <= FIRST_PART_LINES && join(lines).encodeToByteArray().size <= MAX_PART) return listOf(join(lines))
        val split = listOf(lines.take(FIRST_PART_LINES), lines.drop(FIRST_PART_LINES)).filter { it.isNotEmpty() }.map(::join)
        return if (split.all { it.encodeToByteArray().size <= MAX_PART }) split else lines.map { "$it\n" }
    }

    fun lines(text: String, width: Int = WIDTH): List<G1Line> {
        val end = text.trimEnd().length
        if (end == 0) return emptyList()
        val out = mutableListOf<G1Line>()
        var at = 0
        while (at <= end) {
            val stop = text.indexOf('\n', at).let { if (it < 0 || it > end) end else it }
            wrap(text.substring(at, stop).trimEnd(), at, width, out)
            at = stop + 1
        }
        return out
    }

    private fun wrap(paragraph: String, offset: Int, width: Int, out: MutableList<G1Line>) {
        var at = 0
        while (true) {
            val rest = paragraph.substring(at)
            val fits = fitting(rest, width)
            if (fits == rest.length) {
                out += G1Line(rest, offset + at)
                return
            }
            // Break at the last space that fits; a longer word is cut, but never inside a surrogate pair.
            val space = rest.lastIndexOf(' ', fits)
            val cut = if (space > 0) space else fits
            out += G1Line(rest.substring(0, cut).trimEnd(), offset + at)
            at += cut
            while (at < paragraph.length && paragraph[at] == ' ') at++
        }
    }

    private fun fitting(s: String, width: Int): Int {
        var x = 0
        var i = 0
        while (i < s.length) {
            val pair = s[i].isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()
            x += if (pair) WIDE else width(s[i])
            if (x > width && i > 0) return i
            i += if (pair) 2 else 1
        }
        return s.length
    }

    private fun width(c: Char): Int = when {
        c in "ijl.,:;'!|I" -> 6
        c in " ftr()[]-\"" -> 8
        c in "mwMW@%" -> 20
        c.isUpperCase() -> 16
        c.code < LATIN_END -> 12
        else -> WIDE
    }

    private const val WIDE = 22

    /** End of Latin, Greek and Cyrillic; what follows is mostly full width. */
    private const val LATIN_END = 0x0530
}
