package net.prototux.nothingeven.core.providers.decision

import kotlinx.serialization.json.JsonObject
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.str

/**
 * The local decision model: v1's regex classification ([RuleSignals]) as answers to the [CueQuestions]. Always
 * available, no network, and the fallback when a remote model is down or slow. It answers only what the
 * rules can judge (worth, kind and urgency); the model-call gate, topic repeats, rhetorical and addressed
 * questions, follow-ups, topic boundaries and fact checks are left out (v1 folds numbers into knowledge cues),
 * so the caller's own defaults apply.
 */
class RulesDecisionModel(private val minWords: Int = DEFAULT_MIN_WORDS) : DecisionModel {
    override val id = ID

    override suspend fun decide(state: JsonObject, questions: Map<String, Question>): ProviderResult<Map<String, Answer>> =
        ProviderResult.Ok(answers(state[CueWindow.SEGMENT].str().orEmpty(), questions.keys))

    /** The answers for [segment], synchronously (the eval harness and the engine's own `feed`). */
    fun answers(segment: String, asked: Set<String> = CueQuestions.all.keys): Map<String, Answer> {
        val top = RuleSignals.candidates(segment, minWords).firstOrNull()
        val worth = if (top != null) 1.0 else 0.0
        return buildMap<String, Answer> {
            put(CueQuestions.WORTH_A_CUE, Answer.Noul(worth))
            put(CueQuestions.CUE_KIND, Answer.Choice(top?.kind ?: CueQuestions.NONE))
            put(CueQuestions.URGENCY, Answer.Score(if (top?.kind == CueQuestions.QUESTION) CueQuestions.ANSWER_SOON else CueQuestions.CAN_WAIT))
        }.filterKeys { it in asked }
    }

    companion object {
        const val ID = "rules"

        /** v1 `min_words`: one segment this long is worth a hint on its own. */
        const val DEFAULT_MIN_WORDS = 12
    }
}
