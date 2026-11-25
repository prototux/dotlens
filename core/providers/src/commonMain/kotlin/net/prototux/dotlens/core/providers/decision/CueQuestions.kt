package net.prototux.nothingeven.core.providers.decision

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One transcript window to decide on: the newest final [segment], the transcript tail before it ([context],
 * whole segments, newest last) and the titles of cues shown recently. Sent as the System One `state`.
 */
data class CueWindow(val segment: String, val context: String, val recentCues: List<String> = emptyList()) {
    fun toState(): JsonObject = buildJsonObject {
        put(SEGMENT, segment)
        put(TRANSCRIPT, context)
        put(RECENT_CUES, JsonArray(recentCues.map { JsonPrimitive(it) }))
    }

    companion object {
        const val SEGMENT = "segment"
        const val TRANSCRIPT = "transcript"
        const val RECENT_CUES = "recent_cues"
    }
}

/**
 * The ten Conversate questions of `SP/research/jev_laya.md` §4, asked about every window that passes the
 * session gates. A design hypothesis there, not validated on real transcripts: the eval harness measures them.
 */
object CueQuestions {
    const val WORTH_A_CUE = "worth_a_cue"
    const val CUE_KIND = "cue_kind"
    const val URGENCY = "urgency"
    const val TOPIC_REPEAT = "topic_repeat"
    const val RHETORICAL = "question_is_rhetorical"
    const val ADDRESSED = "addressed_to_wearer"
    const val NEEDS_FOLLOWUP = "needs_followup"
    const val BOUNDARY = "summarizable_boundary"
    const val LLM_NEEDED = "llm_call_needed"
    const val FACT_CHECK = "fact_check_candidate"

    /** `cue_kind` labels; [NONE] is the principled "skip". */
    const val QUESTION = "question"
    const val KNOWLEDGE = "knowledge"
    const val PEOPLE = "people"
    const val SUGGEST = "suggest"
    const val NONE = "none"

    /** `urgency` levels. */
    const val CAN_WAIT = 0
    const val ANSWER_SOON = 1
    const val ANSWER_NOW = 2

    val all: Map<String, Question> = linkedMapOf(
        WORTH_A_CUE to Question.Noul("The newest segment is worth showing the wearer a cue card for."),
        CUE_KIND to Question.Choice(
            "Which kind of cue card best fits the newest segment.",
            linkedMapOf(
                QUESTION to "a question was asked that the wearer may want to answer",
                KNOWLEDGE to "a term, number, date or fact the wearer may not know",
                PEOPLE to "a named person or company the wearer may not know",
                SUGGEST to "the wearer is expected to say something next",
                NONE to "nothing worth a cue",
            ),
        ),
        URGENCY to Question.Score(
            "How soon the wearer needs the cue.",
            listOf("can wait", "answer soon", "answer now"),
        ),
        TOPIC_REPEAT to Question.Noul("The newest segment restates a topic already covered by one of the recent cues."),
        RHETORICAL to Question.Noul("The question in the newest segment is rhetorical or already answered in the same sentence."),
        ADDRESSED to Question.Noul("The question in the newest segment is directed at the listener, not at someone else in the room."),
        NEEDS_FOLLOWUP to Question.Noul("A natural next question would help the wearer keep the conversation moving."),
        BOUNDARY to Question.Noul("The conversation has just closed a topic rather than being mid-thought."),
        LLM_NEEDED to Question.Noul("Writing a cue for this segment needs a language model; a canned answer or nothing would not do."),
        FACT_CHECK to Question.Noul("The newest segment makes a checkable factual claim (a number, a date or a named fact)."),
    )
}
