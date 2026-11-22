package net.prototux.nothingeven.core.providers.notes

/**
 * One note file as Markor, Obsidian or any editor writes it: optional YAML front matter (`pinned: true` is ours,
 * other lines are kept as they are), then a `# Title` line, then the body. A file without a heading is titled
 * after its name.
 */
internal data class MarkdownNote(val title: String, val body: String, val pinned: Boolean, val frontMatter: List<String> = emptyList()) {
    fun render(): String = buildString {
        val matter = frontMatter + listOfNotNull(if (pinned) PINNED_LINE else null)
        if (matter.isNotEmpty()) {
            append(FENCE).append('\n')
            matter.forEach { append(it).append('\n') }
            append(FENCE).append('\n')
        }
        append("# ").append(title.replace('\n', ' ').trim()).append("\n\n")
        append(body.trimEnd()).append('\n')
    }

    companion object {
        const val EXTENSION = ".md"
        private const val FENCE = "---"
        private const val PINNED_LINE = "pinned: true"
        private val PINNED = Regex("""^pinned:\s*(true|false|yes|no)\s*$""", RegexOption.IGNORE_CASE)

        /** Longest file-name stem we make from a title. */
        private const val MAX_STEM = 60

        fun parse(fileName: String, text: String): MarkdownNote {
            var rest = text.replace("\r\n", "\n")
            val matter = mutableListOf<String>()
            if (rest.startsWith("$FENCE\n")) {
                val end = rest.indexOf("\n$FENCE", FENCE.length)
                if (end >= 0) {
                    matter += rest.substring(FENCE.length + 1, maxOf(end, FENCE.length + 1)).split('\n').filter { it.isNotEmpty() }
                    rest = rest.substring(end + FENCE.length + 1).removePrefix("\n")
                }
            }
            val pinned = matter.any { PINNED.matches(it.trim()) && it.substringAfter(':').trim().lowercase() in setOf("true", "yes") }
            val kept = matter.filterNot { PINNED.matches(it.trim()) }
            val lines = rest.trimStart('\n').split('\n')
            val head = lines.firstOrNull()?.takeIf { it.startsWith("# ") }
            val title = head?.removePrefix("# ")?.trim() ?: fileName.removeSuffix(EXTENSION)
            val body = (if (head != null) lines.drop(1) else lines).joinToString("\n").trim('\n')
            return MarkdownNote(title, body, pinned, kept)
        }

        /** `Shopping list!` -> `shopping-list`; letters of any script are kept, everything else becomes `-`. */
        fun stem(title: String): String {
            val s = title.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("")
                .replace(Regex("-+"), "-").trim('-').take(MAX_STEM).trimEnd('-')
            return s.ifEmpty { "note" }
        }
    }
}
