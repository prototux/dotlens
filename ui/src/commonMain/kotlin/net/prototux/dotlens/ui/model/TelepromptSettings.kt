package net.prototux.nothingeven.ui.model

/** The three modes of 2.4.1 Teleprompt (v1 `teleprompter.mode`: manual, auto, ai). */
enum class TelepromptMode(override val config: String, val label: String, val help: String) : ConfigValue {
    Manual("manual", "Manual", "You scroll with the touchpad or the ring"),
    Auto("auto", "Auto scroll", "Scrolls at the speed below"),
    AiFollow("ai", "Follow my voice", "Scrolls as you read aloud (your speech-to-text provider listens)"),
}

data class TelepromptSettings(
    val mode: TelepromptMode = TelepromptMode.Manual,
    /** Auto-scroll speed (v1 `wpm`, default 140). */
    val wordsPerMinute: Int = 140,
) {
    companion object {
        val SPEEDS = listOf(100, 120, 140, 160, 180, 200, 220)
    }
}

/** Words in [text], as the reading-time estimate counts them. */
fun wordCount(text: String): Int = text.split(Regex("\\s+")).count { it.isNotEmpty() }

/** Whole minutes (at least 1 for any text) to read [words] at [wpm]. */
fun readingMinutes(words: Int, wpm: Int): Int = if (words == 0) 0 else ((words + wpm - 1) / wpm.coerceAtLeast(1))
