package net.prototux.nothingeven.core.providers.notes

/**
 * One note file as Markor, Obsidian or any editor writes it: optional YAML front matter, then a `# Title` line,
 * then the body. A file without a heading is titled after its name.
 *
 * The file is the user's: [edit] replaces only the parts that changed (the heading's text, the body, the value of
 * a `pinned:` key) and keeps every other byte as it was, line endings (CRLF or LF), front matter, blank lines and
 * a missing final newline included. A pin goes into the front matter only when the file already has a `pinned:`
 * key ([pinned] is null otherwise and the app keeps the pin itself, see [NotePins]).
 */
internal class MarkdownNote private constructor(
    private val text: String,
    private val newline: String,
    /** The value of the `pinned:` key, as a range of [text]. */
    private val pinValue: IntRange?,
    /** The heading line without its line end, as a range of [text]. */
    private val heading: IntRange?,
    /** Where a heading goes when the file has none: after the front matter and the blank lines that follow. */
    private val headingSlot: Int,
    /** The body, from its first non-blank line to its last non-blank character. */
    private val bodyStart: Int,
    private val bodyEnd: Int,
    private val fileTitle: String,
) {
    val title: String = heading?.let { text.substring(it).removePrefix("#").trim() } ?: fileTitle

    val body: String = text.substring(bodyStart, bodyEnd).replace("\r\n", "\n")

    /** The front matter's pin; null when the file has no `pinned:` key. */
    val pinned: Boolean? = pinValue?.let { text.substring(it).lowercase() in TRUE }

    /** The file's text with [title], [body] and [pinned] applied; the same text when nothing changed. */
    fun edit(title: String, body: String, pinned: Boolean): String {
        val edits = mutableListOf<Edit>()
        if (pinValue != null && pinned != this.pinned) edits += Edit(pinValue, pinned.toString())
        val cleanTitle = title.replace('\n', ' ').trim()
        if (cleanTitle != this.title) {
            edits += if (heading != null) Edit(heading, "# $cleanTitle") else Edit(IntRange(headingSlot, headingSlot - 1), "# $cleanTitle$newline$newline")
        }
        val cleanBody = body.trim('\n')
        if (cleanBody != this.body) edits += bodyEdit(cleanBody)
        // From the end, so earlier ranges stay valid; at one position the body goes in first, so a new heading
        // ends up in front of it.
        return edits.sortedWith(compareByDescending<Edit> { it.range.first }.thenByDescending { it.isBody })
            .fold(text) { acc, e -> acc.replaceRange(e.range, e.with) }
    }

    private class Edit(val range: IntRange, val with: String, val isBody: Boolean = false)

    /** The body's range and new text; a body added to a file that had none gets a line end before it and one after. */
    private fun bodyEdit(body: String): Edit {
        val lines = body.replace("\n", newline)
        if (bodyStart < bodyEnd) return Edit(IntRange(bodyStart, bodyEnd - 1), lines, isBody = true)
        val before = text.substring(0, bodyStart)
        val lead = when {
            before.isEmpty() || before.endsWith(newline + newline) -> ""
            before.endsWith(newline) -> if (heading != null) newline else ""
            else -> if (heading != null) newline + newline else newline
        }
        val tail = if (bodyStart == text.length && lines.isNotEmpty()) newline else ""
        return Edit(IntRange(bodyStart, bodyStart - 1), lead + lines + tail, isBody = true)
    }

    companion object {
        const val EXTENSION = ".md"
        private const val FENCE = "---"
        private val PINNED = Regex("""^\s*pinned:\s*(true|false|yes|no)\s*$""", RegexOption.IGNORE_CASE)
        private val TRUE = setOf("true", "yes")

        /** Longest file-name stem we make from a title. */
        private const val MAX_STEM = 60

        /** A new note file, written by us: heading, blank line, body (no front matter; the pin is the app's). */
        fun render(title: String, body: String): String = "# ${title.replace('\n', ' ').trim()}\n\n${body.trimEnd()}\n"

        fun parse(fileName: String, text: String): MarkdownNote {
            val newline = if ("\r\n" in text) "\r\n" else "\n"
            val lines = lines(text)
            var i = 0
            var pinValue: IntRange? = null
            if (lines.isNotEmpty() && lines[0].content(text) == FENCE) {
                val close = (1 until lines.size).firstOrNull { lines[it].content(text) == FENCE }
                if (close != null) {
                    pinValue = (1 until close).firstNotNullOfOrNull { n -> pinRange(text, lines[n]) }
                    i = close + 1
                }
            }
            while (i < lines.size && lines[i].content(text).isBlank()) i++
            val headingSlot = if (i < lines.size) lines[i].start else text.length
            var heading: IntRange? = null
            if (i < lines.size && lines[i].content(text).startsWith("# ")) {
                heading = IntRange(lines[i].start, lines[i].contentEnd - 1)
                i++
                while (i < lines.size && lines[i].content(text).isBlank()) i++
            }
            val bodyStart = if (i < lines.size) lines[i].start else text.length
            var bodyEnd = text.length
            while (bodyEnd > bodyStart && (text[bodyEnd - 1] == '\n' || text[bodyEnd - 1] == '\r')) bodyEnd--
            return MarkdownNote(text, newline, pinValue, heading, headingSlot, bodyStart, bodyEnd, fileName.removeSuffix(EXTENSION))
        }

        /** `Shopping list!` -> `shopping-list`; letters of any script are kept, everything else becomes `-`. */
        fun stem(title: String): String {
            val s = title.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("")
                .replace(Regex("-+"), "-").trim('-').take(MAX_STEM).trimEnd('-')
            return s.ifEmpty { "note" }
        }

        /** One line of the file: [start] to [contentEnd] without its line end. */
        private class Line(val start: Int, val contentEnd: Int) {
            fun content(text: String): String = text.substring(start, contentEnd)
        }

        private fun lines(text: String): List<Line> {
            val out = mutableListOf<Line>()
            var start = 0
            while (start < text.length) {
                val lf = text.indexOf('\n', start)
                val end = if (lf < 0) text.length else lf
                val contentEnd = if (end > start && text[end - 1] == '\r') end - 1 else end
                out += Line(start, contentEnd)
                start = end + 1
            }
            return out
        }

        private fun pinRange(text: String, line: Line): IntRange? {
            val m = PINNED.find(line.content(text)) ?: return null
            val value = m.groups[1]!!.range
            return IntRange(line.start + value.first, line.start + value.last)
        }
    }
}
