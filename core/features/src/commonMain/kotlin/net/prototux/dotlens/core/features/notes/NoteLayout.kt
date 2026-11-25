package net.prototux.nothingeven.core.features.notes

import net.prototux.nothingeven.core.device.notes.NoteDetail
import net.prototux.nothingeven.core.device.notes.NotePageText
import net.prototux.nothingeven.core.device.notes.NoteSummary
import net.prototux.nothingeven.core.features.evenai.LocalTime
import net.prototux.nothingeven.core.providers.notes.Note
import kotlin.time.Instant

/**
 * How a note is cut for the glasses' list and detail pages. The firmware's line width and page height are
 * unknown (2.4.1 `NoteDetailPage.pageLineCount`, never captured): [LINE_CHARS] and [PAGE_LINES] are ours,
 * unverified on hardware. Lines wrap at spaces; a word longer than a line is split.
 */
internal class NoteLayout(private val time: LocalTime, private val now: () -> Instant) {
    fun summary(wireId: String, n: Note) = NoteSummary(wireId, n.title.ifBlank { UNTITLED }, firstLine(n.body), stamp(n.modified), n.pinned)

    fun detail(wireId: String, n: Note): NoteDetail {
        val lines = lines(n.body)
        return NoteDetail(wireId, n.title.ifBlank { UNTITLED }, stamp(n.modified), n.pinned, pages(lines.size), lines.size)
    }

    /** Null when [page] is past the end. */
    fun page(wireId: String, n: Note, page: Int): NotePageText? {
        val lines = lines(n.body)
        if (page < 0 || page >= pages(lines.size)) return null
        val start = page * PAGE_LINES
        val slice = lines.drop(start).take(PAGE_LINES)
        return NotePageText(wireId, page, start, slice.size, slice.joinToString("\n"))
    }

    /** `14:05` today, `11-20` this year, `2025-11-20` before. */
    fun stamp(at: Instant): String {
        val c = time.civil(at)
        val today = time.civil(now())
        fun two(n: Int) = n.toString().padStart(2, '0')
        return when {
            time.sameDay(at, now()) -> time.clock(at)
            c.year == today.year -> "${two(c.month)}-${two(c.day)}"
            else -> "${c.year}-${two(c.month)}-${two(c.day)}"
        }
    }

    companion object {
        const val LINE_CHARS = 30
        const val PAGE_LINES = 6
        const val SUMMARY_CHARS = 60
        const val UNTITLED = "Untitled"

        fun pages(lineCount: Int): Int = maxOf(1, (lineCount + PAGE_LINES - 1) / PAGE_LINES)

        fun lines(text: String): List<String> = text.trim().split('\n').flatMap { wrap(it.trimEnd()) }.let { if (it == listOf("")) emptyList() else it }

        fun wrap(paragraph: String, width: Int = LINE_CHARS): List<String> {
            if (paragraph.isEmpty()) return listOf("")
            val out = mutableListOf<String>()
            val line = StringBuilder()
            for (word in paragraph.split(' ').filter { it.isNotEmpty() }) {
                var w = word
                while (w.length > width) {
                    if (line.isNotEmpty()) out += line.toString().also { line.clear() }
                    out += w.take(width)
                    w = w.drop(width)
                }
                when {
                    line.isEmpty() -> line.append(w)
                    line.length + 1 + w.length <= width -> line.append(' ').append(w)
                    else -> {
                        out += line.toString()
                        line.clear().append(w)
                    }
                }
            }
            if (line.isNotEmpty() || out.isEmpty()) out += line.toString()
            return out
        }

        fun firstLine(body: String): String =
            body.lineSequence().map { it.trim().trimStart('#', '-', '*', ' ') }.firstOrNull { it.isNotEmpty() }.orEmpty().take(SUMMARY_CHARS)
    }
}
