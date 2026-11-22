package net.prototux.nothingeven.core.data.db.conversate

import kotlin.math.ln

/** One searchable piece of a document; [heading] is the Markdown heading it sits under. */
internal data class KbPiece(val heading: String, val text: String)

/**
 * Text handling of the knowledge base: Markdown or plain text cut into [MAX_CHUNK] pieces along paragraphs (a
 * heading starts a new piece), query terms, a local ranking (the same for FTS5, FTS4 and the plain scan) and
 * the snippet a citation quotes. Ours; sizes picked so a few snippets fit a cue prompt.
 */
internal object KbText {
    const val MAX_CHUNK = 900
    const val SNIPPET = 220
    private const val MAX_TERMS = 12
    private const val MIN_TERM = 3

    private val TERM = Regex("""[\p{L}\p{N}]+""")
    private val HEADING = Regex("""^#{1,6}\s+(.*)$""")
    private val STOP = setOf(
        "the", "and", "for", "are", "but", "not", "you", "all", "any", "can", "had", "her", "was", "one", "our", "out",
        "has", "have", "his", "how", "its", "may", "now", "see", "she", "who", "did", "get", "him", "let", "say", "too",
        "use", "that", "this", "with", "from", "they", "will", "would", "there", "their", "what", "about", "which",
        "when", "were", "been", "into", "than", "then", "them", "these", "some", "could", "just", "like", "also", "very",
    )

    fun chunks(body: String): List<KbPiece> {
        val out = mutableListOf<KbPiece>()
        var heading = ""
        val current = StringBuilder()
        fun flush() {
            if (current.isNotBlank()) out += KbPiece(heading, current.toString().trim())
            current.clear()
        }
        for (paragraph in body.replace("\r\n", "\n").split(Regex("""\n\s*\n"""))) {
            val lines = paragraph.trim().lines()
            val head = lines.firstOrNull()?.let { HEADING.matchEntire(it.trim()) }
            if (head != null) {
                flush()
                heading = head.groupValues[1].trim()
            }
            val text = (if (head != null) lines.drop(1) else lines).joinToString("\n").trim()
            if (text.isEmpty()) continue
            for (part in split(text)) {
                if (current.isNotEmpty() && current.length + part.length + 2 > MAX_CHUNK) flush()
                if (current.isNotEmpty()) current.append("\n\n")
                current.append(part)
            }
        }
        flush()
        return out
    }

    /** Distinct lower-case words of at least [MIN_TERM] letters that are not stop words; the last ones win. */
    fun terms(query: String): List<String> =
        TERM.findAll(query.lowercase()).map { it.value }.filter { it.length >= MIN_TERM && it !in STOP }
            .toList().asReversed().distinct().take(MAX_TERMS)

    /** Coverage of the terms first, then how often they occur (log-damped), then shortness. */
    fun score(text: String, terms: List<String>): Double {
        if (terms.isEmpty()) return 0.0
        val words = TERM.findAll(text.lowercase()).map { it.value }.groupingBy { it }.eachCount()
        val present = terms.filter { it in words }
        if (present.isEmpty()) return 0.0
        val frequency = present.sumOf { 1.0 + ln(words.getValue(it).toDouble()) }
        val coverage = present.size.toDouble() / terms.size
        return coverage * 10 + frequency - ln(1.0 + words.values.sum() / 100.0)
    }

    /** About [SNIPPET] characters around the first term found, cut on spaces. */
    fun snippet(text: String, terms: List<String>): String {
        val flat = text.replace(Regex("""\s+"""), " ").trim()
        if (flat.length <= SNIPPET) return flat
        val lower = flat.lowercase()
        val hit = terms.mapNotNull { t -> lower.indexOf(t).takeIf { it >= 0 } }.minOrNull() ?: 0
        var start = (hit - SNIPPET / 3).coerceAtLeast(0)
        var end = (start + SNIPPET).coerceAtMost(flat.length)
        if (start > 0) flat.indexOf(' ', start).takeIf { it in start until hit }?.let { start = it + 1 }
        if (end < flat.length) flat.lastIndexOf(' ', end).takeIf { it > start }?.let { end = it }
        return (if (start > 0) "…" else "") + flat.substring(start, end).trim() + (if (end < flat.length) "…" else "")
    }

    /** A paragraph longer than [MAX_CHUNK] in pieces cut at sentence ends or spaces. */
    private fun split(text: String): List<String> {
        if (text.length <= MAX_CHUNK) return listOf(text)
        val out = mutableListOf<String>()
        var rest = text
        while (rest.length > MAX_CHUNK) {
            val window = rest.substring(0, MAX_CHUNK)
            val cut = listOf(". ", "! ", "? ", "\n", " ").firstNotNullOfOrNull { mark ->
                window.lastIndexOf(mark).takeIf { it > MAX_CHUNK / 2 }?.plus(mark.length)
            } ?: MAX_CHUNK
            out += rest.substring(0, cut).trim()
            rest = rest.substring(cut)
        }
        if (rest.isNotBlank()) out += rest.trim()
        return out
    }
}
