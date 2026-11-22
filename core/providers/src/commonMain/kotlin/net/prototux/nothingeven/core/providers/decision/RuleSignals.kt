package net.prototux.nothingeven.core.providers.decision

/**
 * The cheap local signals of the Conversate rules (ported from evenapp v1 `python/eveng2/native/conversate_engine.py`,
 * `WORD`, `QUESTION_MARK`, `PROPER`, `ACRONYM`, `NUMBER`, `SMALL_CAPITALS` and the candidate ladder of `feed`;
 * docs/CONVERSATE.md §5.1). Letters are Unicode where v1 matched ASCII capitals only.
 */
object RuleSignals {
    private val WORD = Regex("""[\p{L}\p{N}_'’-]+""")
    private val QUESTION_MARK = Regex("""[?？]\s*$""")
    private val PROPER = Regex("""\b\p{Lu}[\p{L}\p{N}_'’-]{2,}\b""")
    private val ACRONYM = Regex("""\b\p{Lu}{2,6}\b""")
    private val NUMBER = Regex("""\b\d[\d., ]*%?\b|\$\s?\d|\b€\s?\d|\b\d{1,2}[:/]\d{2}\b""")

    /** Capitalised words that are not names (v1 `SMALL_CAPITALS`). */
    private val SMALL_CAPITALS = setOf(
        "I", "OK", "Okay", "Mr", "Mrs", "Ms", "Dr", "Hi", "Hello", "Hey", "Yes", "No", "Thanks", "Thank", "Right", "Sure",
        "Good", "The", "That", "What", "When", "How", "Why", "Who", "Where", "Which", "And", "But",
    )

    /** One reason to ask for a cue, best first in [candidates]. [kind] is a [CueQuestions] `cue_kind` label. */
    data class Candidate(val kind: String, val reason: String, val trigger: List<String>)

    fun words(text: String): List<String> = WORD.findAll(text).map { it.value }.toList()

    fun wordCount(text: String): Int = WORD.findAll(text).count()

    fun endsWithQuestion(text: String): Boolean = QUESTION_MARK.containsMatchIn(text)

    fun hasFact(text: String): Boolean = NUMBER.containsMatchIn(text)

    /** v1 `feed`'s ladder: question > number/date/abbreviation > name > a long segment. */
    fun candidates(text: String, minWords: Int): List<Candidate> {
        val words = words(text)
        val names = PROPER.findAll(text).map { it.value }.filter { it !in SMALL_CAPITALS }.toList()
        val facts = NUMBER.findAll(text).map { it.value }.toList()
        val acronyms = ACRONYM.findAll(text).map { it.value }.filter { it !in SMALL_CAPITALS }.toList()
        return buildList {
            if (endsWithQuestion(text)) add(Candidate(CueQuestions.QUESTION, "a question was just asked", words.takeLast(6)))
            if (facts.isNotEmpty() || acronyms.isNotEmpty()) {
                add(Candidate(CueQuestions.KNOWLEDGE, "a number, date or abbreviation came up", (facts + acronyms).take(4)))
            }
            if (names.isNotEmpty()) add(Candidate(CueQuestions.PEOPLE, "an unfamiliar name came up", names.take(3)))
            if (words.size >= minWords) add(Candidate(CueQuestions.KNOWLEDGE, "enough context has accumulated for a hint", emptyList()))
        }
    }

    /** v1 `_key`: the sorted distinct lower-case words among the first 14, for topic dedup. */
    fun topicKey(text: String): Set<String> = words(text).take(KEY_WORDS).map { it.lowercase() }.toSet()

    private const val KEY_WORDS = 14
}
