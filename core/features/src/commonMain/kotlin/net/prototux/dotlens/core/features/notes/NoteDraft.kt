package net.prototux.nothingeven.core.features.notes

/**
 * The QuickNote voice draft: finished dictations plus the one in progress, and what the glasses show. [edit]
 * gives the 2.4.1 `NoteDraftAsrResult` shape that brings the glasses from what they show to [text]:
 * `replaceFrom` read as "keep the first n characters (UTF-16 units) and append the text", as for the Even AI
 * question (unverified on hardware).
 */
internal class NoteDraft {
    data class Edit(val replaceFrom: Int, val tail: String, val lines: Int)

    private val parts = mutableListOf<String>()
    private var live = ""
    private var shown = ""

    val text: String get() = (parts + live).filter { it.isNotBlank() }.joinToString(" ")

    /** The dictation in progress now reads [t]. */
    fun live(t: String) {
        live = t.trim()
    }

    /** The dictation in progress ended as [t]. */
    fun finish(t: String) {
        t.trim().takeIf { it.isNotEmpty() }?.let { parts += it }
        live = ""
    }

    /** Takes back the dictation in progress, else the last finished one. False when there was nothing. */
    fun undo(): Boolean = when {
        live.isNotEmpty() -> true.also { live = "" }
        parts.isNotEmpty() -> true.also { parts.removeAt(parts.lastIndex) }
        else -> false
    }

    fun clear() {
        parts.clear()
        live = ""
        shown = ""
    }

    fun edit(): Edit {
        val t = text
        var n = shown.commonPrefixWith(t).length
        if (n > 0 && t[n - 1].isHighSurrogate()) n--
        shown = t
        return Edit(n, t.substring(n), NoteLayout.lines(t).size)
    }

    companion object {
        /** A saved draft is titled with its first words. Ours. */
        const val TITLE_WORDS = 6
        const val TITLE_CHARS = 48

        fun title(text: String): String {
            val words = text.trim().split(Regex("\\s+"))
            val head = words.take(TITLE_WORDS).joinToString(" ").take(TITLE_CHARS)
            return if (words.size > TITLE_WORDS || head.length < text.trim().length) "$head…" else head
        }
    }
}
