package net.prototux.nothingeven.core.features.teleprompt

/**
 * Where a speaker is in a script, from what they just said: the last [HEARD] words heard are matched against a
 * window of [WINDOW] script words from the current position, and the best match at or above [MIN_RATIO] moves the
 * position to the word after the last one matched. Never moves back on its own; [jumpTo] does (the wearer
 * scrolled). Ported from evenapp v1 `python/eveng2/native/teleprompt.py` (`_follow`, `difflib.SequenceMatcher`);
 * ours: v1 moved past as many words as were heard, which overshot when the heard words began before the position.
 */
class ScriptFollower(private val script: String) {
    private class Word(val text: String, val start: Int)

    private val words: List<Word> = WORD.findAll(script).map { Word(it.value.lowercase(), it.range.first) }.toList()
    private var cursor = 0

    /** Character offset of the next word to be said; the script's length at the end. */
    val position: Int get() = words.getOrNull(cursor)?.start ?: script.length

    /** Feeds a transcript; returns the new [position] when it moved, else null. */
    fun heard(text: String): Int? {
        val heard = WORD.findAll(text).map { it.value.lowercase() }.toList().takeLast(HEARD)
        if (heard.isEmpty()) return null
        var best = 0.0
        var end = -1
        val window = words.subList(cursor, minOf(words.size, cursor + WINDOW)).map { it.text }
        for (i in window.indices) {
            val m = match(heard, window.subList(i, minOf(window.size, i + heard.size)))
            val ratio = 2.0 * m.matched / (heard.size + minOf(heard.size, window.size - i))
            if (ratio > best) {
                best = ratio
                end = cursor + i + m.endInB
            }
        }
        if (end < 0 || best < MIN_RATIO) return null
        val moved = minOf(end, words.size)
        if (moved == cursor) return null
        cursor = moved
        return position
    }

    /** The speaker is at character [offset] (the wearer scrolled there): following resumes from that word. */
    fun jumpTo(offset: Int) {
        val i = words.indexOfFirst { it.start >= offset }
        cursor = if (i < 0) words.size else i
    }

    companion object {
        /** v1: the last 8 words heard, a window of 80, a ratio of at least 0.5. */
        const val HEARD = 8
        const val WINDOW = 80
        const val MIN_RATIO = 0.5

        private val WORD = Regex("[\\p{L}\\p{N}_']+")

        /** `difflib.SequenceMatcher(None, a, b).ratio()`: 2 * matched / total, matched by longest common blocks. */
        internal fun ratio(a: List<String>, b: List<String>): Double {
            val total = a.size + b.size
            return if (total == 0) 1.0 else 2.0 * match(a, b).matched / total
        }

        /** Words matched, and where in [b] the last matched block ends (0 when none). */
        internal class Match(val matched: Int, val endInB: Int)

        internal fun match(a: List<String>, b: List<String>): Match {
            var end = 0
            val matched = blocks(a, 0, a.size, b, 0, b.size) { end = maxOf(end, it) }
            return Match(matched, end)
        }

        /** The longest common run, then the same on each side of it (difflib's `get_matching_blocks`). */
        private fun blocks(a: List<String>, a0: Int, a1: Int, b: List<String>, b0: Int, b1: Int, ends: (Int) -> Unit): Int {
            var bestI = a0
            var bestJ = b0
            var size = 0
            for (i in a0 until a1) {
                for (j in b0 until b1) {
                    var k = 0
                    while (i + k < a1 && j + k < b1 && a[i + k] == b[j + k]) k++
                    if (k > size) {
                        bestI = i
                        bestJ = j
                        size = k
                    }
                }
            }
            if (size == 0) return 0
            ends(bestJ + size)
            return size + blocks(a, a0, bestI, b, b0, bestJ, ends) + blocks(a, bestI + size, a1, b, bestJ + size, b1, ends)
        }
    }
}
