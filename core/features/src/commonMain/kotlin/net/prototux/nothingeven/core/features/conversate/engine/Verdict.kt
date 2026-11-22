package net.prototux.nothingeven.core.features.conversate.engine

import net.prototux.nothingeven.core.device.conversate.CueKind
import net.prototux.nothingeven.core.providers.decision.Answer
import net.prototux.nothingeven.core.providers.decision.CueQuestions
import net.prototux.nothingeven.core.providers.decision.RuleSignals

/**
 * What the decision model made of a window: the cue to ask for ([kind] null = none), whether it may interrupt
 * a card on screen ([urgent]), whether it repeats a recent cue, and whether the talk just closed a topic
 * ([boundary], which may trigger a mid-session summary).
 */
data class Verdict(
    val kind: CueKind?,
    val reason: String,
    val trigger: List<String> = emptyList(),
    val urgent: Boolean = false,
    val repeat: Boolean = false,
    val boundary: Boolean = false,
    val decidedBy: String,
)

/**
 * Answers to the [CueQuestions] -> one [Verdict]. Each question takes the model's answer when it is trusted
 * ([net.prototux.nothingeven.core.providers.decision.AnswerMeta.trusted]: `answer_confidence` and `route`,
 * never `confidence`), else the rules' answer, else nothing. How the ten answers combine is ours (the
 * questions are a hypothesis, `SP/research/jev_laya.md` §4); the eval harness measures it.
 */
object Verdicts {
    fun combine(
        model: Map<String, Answer>,
        rules: Map<String, Answer>,
        candidates: List<RuleSignals.Candidate>,
        segment: String,
        minConfidence: Double,
        decidedBy: String,
    ): Verdict {
        fun pick(q: String): Answer? = model[q]?.takeIf { it.meta.trusted(minConfidence) } ?: rules[q]
        fun yes(q: String): Boolean? = (pick(q) as? Answer.Noul)?.yes

        val worth = yes(CueQuestions.WORTH_A_CUE) ?: candidates.isNotEmpty()
        var label = (pick(CueQuestions.CUE_KIND) as? Answer.Choice)?.label ?: CueQuestions.NONE
        if (label == CueQuestions.QUESTION && (yes(CueQuestions.RHETORICAL) == true || yes(CueQuestions.ADDRESSED) == false)) {
            label = CueQuestions.NONE
        }
        if (label == CueQuestions.NONE && worth && yes(CueQuestions.NEEDS_FOLLOWUP) == true) label = CueQuestions.SUGGEST
        // Only a model judges whether the LLM call is worth it; the rules' "worth" already covers them.
        val llmNeeded = (model[CueQuestions.LLM_NEEDED]?.takeIf { it.meta.trusted(minConfidence) } as? Answer.Noul)?.yes
        if (!worth || llmNeeded == false) label = CueQuestions.NONE
        var kind = kindOf(label)
        if (kind == CueKind.Knowledge && yes(CueQuestions.FACT_CHECK) == true) kind = CueKind.FactCheck

        val candidate = candidates.firstOrNull { it.kind == label }
        return Verdict(
            kind = kind,
            reason = candidate?.reason ?: if (kind == null) "the model saw nothing worth a cue" else "the model asked for a $label cue",
            trigger = candidate?.trigger ?: RuleSignals.words(segment).takeLast(TRIGGER_WORDS),
            urgent = (pick(CueQuestions.URGENCY) as? Answer.Score)?.level == CueQuestions.ANSWER_NOW,
            repeat = yes(CueQuestions.TOPIC_REPEAT) == true,
            boundary = yes(CueQuestions.BOUNDARY) == true,
            decidedBy = decidedBy,
        )
    }

    fun kindOf(label: String): CueKind? = when (label) {
        CueQuestions.QUESTION -> CueKind.Question
        CueQuestions.KNOWLEDGE -> CueKind.Knowledge
        CueQuestions.PEOPLE -> CueKind.People
        CueQuestions.SUGGEST -> CueKind.Suggest
        else -> null
    }

    /** v1 hands the last six words of a question to the model as its focus. */
    private const val TRIGGER_WORDS = 6
}
