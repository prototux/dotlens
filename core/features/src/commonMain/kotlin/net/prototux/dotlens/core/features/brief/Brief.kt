package net.prototux.dotlens.core.features.brief

/** The running summary of a talk; every list has the most useful entry first. */
data class Brief(
    val topic: String = "",
    /** Questions put to the wearer that nobody has answered yet. */
    val questions: List<String> = emptyList(),
    /** What someone said they would do. */
    val promises: List<String> = emptyList(),
    /** Names, numbers, dates and places worth keeping. */
    val facts: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = topic.isEmpty() && questions.isEmpty() && promises.isEmpty() && facts.isEmpty()
}

/** What a tap asks for. */
enum class BriefAsk { Answer, Recap }

/** The brief as one small page that fits both glasses (the G1 shows five lines). */
internal object BriefPage {
    const val LINES = 5
    private const val COLUMNS = 40
    const val LISTENING = "Listening\u2026"

    fun of(b: Brief): String {
        if (b.isEmpty) return LISTENING
        val groups = listOf("? " to b.questions, "! " to b.promises, "- " to b.facts)
        // One of each group first, then the seconds: a long list must not push out the others.
        val room = if (b.topic.isEmpty()) LINES else LINES - 1
        val picked = (0 until LINES).flatMap { i -> groups.mapNotNull { (mark, items) -> items.getOrNull(i)?.let { mark to it } } }.take(room)
        val lines = groups.flatMap { (mark, _) -> picked.filter { it.first == mark }.map { clip(mark + it.second) } }
        return (listOfNotNull(b.topic.takeIf { it.isNotEmpty() }?.let(::clip)) + lines).joinToString("\n")
    }

    private fun clip(s: String): String = if (s.length <= COLUMNS) s else s.take(COLUMNS - 1).trimEnd() + "\u2026"
}
