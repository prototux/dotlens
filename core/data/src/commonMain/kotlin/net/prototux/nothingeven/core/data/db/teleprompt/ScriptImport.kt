package net.prototux.nothingeven.core.data.db.teleprompt

sealed interface ScriptImportResult {
    data class Ok(val title: String, val body: String) : ScriptImportResult
    data class Refused(val why: String) : ScriptImportResult
}

/**
 * A `.txt` or `.md` file as a teleprompter script. Plain text is kept as written (line endings normalised);
 * Markdown is flattened to what is read aloud: markup, links' targets, images, HTML and front matter go, a
 * paragraph's soft-wrapped lines are joined, headings and list items stay lines of their own. The title is the
 * first heading, else the file name.
 */
object ScriptImport {
    /** Ours: about two hours of speech; the teleprompt protocol counts pages in uint32, the phone's memory does not. */
    const val MAX_CHARS = 200_000

    private val TEXT = setOf("txt", "text")
    private val MARKDOWN = setOf("md", "markdown")

    fun read(fileName: String, bytes: ByteArray): ScriptImportResult = read(fileName, bytes.decodeToString())

    fun read(fileName: String, content: String): ScriptImportResult {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val text = content.removePrefix(BOM).replace("\r\n", "\n").replace('\r', '\n')
        if (text.length > MAX_CHARS) return ScriptImportResult.Refused("$fileName is over $MAX_CHARS characters")
        val stem = fileName.substringAfterLast('/').substringBeforeLast('.').trim().ifEmpty { DEFAULT_TITLE }
        return when (ext) {
            in TEXT -> ScriptImportResult.Ok(stem, text.trim('\n'))
            in MARKDOWN -> {
                val (title, body) = Markdown.flatten(text)
                ScriptImportResult.Ok(title ?: stem, body)
            }
            else -> ScriptImportResult.Refused("$fileName is not a .txt or .md file")
        }
    }

    private const val BOM = "\uFEFF"
    private const val DEFAULT_TITLE = "Script"
}

/** CommonMark-ish flattening, line based: good enough for scripts, not a Markdown parser. */
internal object Markdown {
    private val FRONT_MATTER = Regex("\\A---\\n.*?\\n---\\n", RegexOption.DOT_MATCHES_ALL)
    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val HEADING = Regex("^ {0,3}#{1,6}\\s+(.*?)\\s*#*\\s*$")
    private val RULE = Regex("^ {0,3}([-*_])( *\\1){2,} *$")
    private val FENCE = Regex("^ {0,3}(```|~~~)")
    private val LIST_ITEM = Regex("^\\s*(?:[-*+]|\\d+[.)])\\s+(?:\\[[ xX]\\]\\s+)?")
    private val QUOTE = Regex("^\\s*(?:>\\s?)+")
    private val LINK_DEFINITION = Regex("^ {0,3}\\[[^\\]]+\\]:\\s+\\S+.*$")
    private val IMAGE = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")
    private val LINK = Regex("\\[([^\\]]+)\\](?:\\([^)]*\\)|\\[[^\\]]*\\])")
    private val HTML_TAG = Regex("</?[A-Za-z][^>]*>")
    private val CODE = Regex("`+([^`]*)`+")
    private val STARS = Regex("(\\*\\*|~~|\\*)(\\S(?:.*?\\S)?)\\1")

    /** Underscores inside a word (snake_case) are not emphasis (CommonMark). */
    private val UNDERSCORES = Regex("(?<!\\w)(__|_)(\\S(?:.*?\\S)?)\\1(?!\\w)")

    /** The first heading (null without one) and the spoken text. */
    fun flatten(markdown: String): Pair<String?, String> {
        val text = COMMENT.replace(FRONT_MATTER.replace(markdown, ""), "")
        var title: String? = null
        val out = mutableListOf<String>()
        val paragraph = mutableListOf<String>()
        var fenced = false
        fun endParagraph() {
            if (paragraph.isNotEmpty()) out += paragraph.joinToString(" ")
            paragraph.clear()
        }
        for (raw in text.lines()) {
            if (FENCE.containsMatchIn(raw)) {
                endParagraph()
                fenced = !fenced
                continue
            }
            if (fenced) {
                out += raw
                continue
            }
            val heading = HEADING.matchEntire(raw)
            when {
                raw.isBlank() || RULE.matches(raw) -> {
                    endParagraph()
                    if (out.isNotEmpty() && out.last().isNotEmpty()) out += ""
                }
                LINK_DEFINITION.matches(raw) -> {}
                heading != null -> {
                    endParagraph()
                    val h = inline(heading.groupValues[1])
                    if (title == null && h.isNotEmpty()) title = h
                    out += h
                }
                LIST_ITEM.containsMatchIn(raw) -> {
                    endParagraph()
                    paragraph += inline(raw.replace(LIST_ITEM, ""))
                }
                else -> paragraph += inline(raw.replace(QUOTE, "").trim())
            }
        }
        endParagraph()
        return title to out.joinToString("\n").trim('\n')
    }

    private fun inline(s: String): String {
        var t = IMAGE.replace(s, "")
        t = LINK.replace(t) { it.groupValues[1] }
        t = HTML_TAG.replace(t, "")
        t = CODE.replace(t) { it.groupValues[1] }
        // Nested emphasis (***x***) needs a second pass.
        repeat(2) {
            t = STARS.replace(t) { m -> m.groupValues[2] }
            t = UNDERSCORES.replace(t) { m -> m.groupValues[2] }
        }
        return t.trim()
    }
}
