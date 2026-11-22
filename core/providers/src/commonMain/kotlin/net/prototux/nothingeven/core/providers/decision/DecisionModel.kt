package net.prototux.nothingeven.core.providers.decision

import kotlinx.serialization.json.JsonObject
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult

/**
 * A typed question about a state, in the System One shape (TypeSafe Jev and Laya `/v1/systemone`,
 * `SP/research/jev_laya.md` §1): pick one label, grade on a scale, or yes/no as a probability.
 */
sealed interface Question {
    val instructions: String

    /** [criteria]: label -> what it means, in the order offered. */
    data class Choice(override val instructions: String, val criteria: Map<String, String>) : Question

    /** [levels]: level 0, 1, ... described in words (Laya requires a description per level). */
    data class Score(override val instructions: String, val levels: List<String>) : Question

    /** Yes or no; "noul" is System One's name for it. */
    data class Noul(override val instructions: String) : Question
}

/**
 * How far an answer can be acted on. Laya reports a calibrated [answerConfidence] and a [route] (`auto` when
 * the model is sure enough to act); its plain `confidence` uses another formula and is never used here
 * (Laya `README.md:1026-1033`, PLAN §5 P5). A hosted Jev answer may carry neither.
 */
data class AnswerMeta(val answerConfidence: Double? = null, val route: String? = null, val abstain: Boolean = false) {
    /** Not abstained, routed `auto` (or unrouted) and at least [minConfidence] when a confidence is given. */
    fun trusted(minConfidence: Double): Boolean =
        !abstain && (route == null || route == ROUTE_AUTO) && (answerConfidence == null || answerConfidence >= minConfidence)

    companion object {
        /** Laya's route for an answer it is confident in (`README.md` response example). */
        const val ROUTE_AUTO = "auto"

        val Certain = AnswerMeta()
    }
}

sealed interface Answer {
    val meta: AnswerMeta

    data class Choice(val label: String, override val meta: AnswerMeta = AnswerMeta.Certain) : Answer

    data class Score(val level: Int, override val meta: AnswerMeta = AnswerMeta.Certain) : Answer

    /** [probability] of yes, 0..1. */
    data class Noul(val probability: Double, override val meta: AnswerMeta = AnswerMeta.Certain) : Answer {
        val yes: Boolean get() = probability >= 0.5
    }
}

/**
 * A cheap classifier that answers typed questions before an expensive model call (PLAN §2.1 `DecisionModel`):
 * the local rules, a self-hosted Laya, or the hosted Jev. A question it cannot answer is left out of the map.
 */
interface DecisionModel : Provider {
    /** `rules`, `laya`, `jev`: what the user picks and the logs name. */
    val id: String

    suspend fun decide(state: JsonObject, questions: Map<String, Question>): ProviderResult<Map<String, Answer>>

    /** One answer map per state, in order. The default asks one state at a time and stops at the first failure. */
    suspend fun decideBatch(states: List<JsonObject>, questions: Map<String, Question>): ProviderResult<List<Map<String, Answer>>> {
        val out = mutableListOf<Map<String, Answer>>()
        for (s in states) {
            when (val r = decide(s, questions)) {
                is ProviderResult.Failed -> return r
                is ProviderResult.Ok -> out += r.value
            }
        }
        return ProviderResult.Ok(out)
    }

    companion object Kind : ProviderKind<DecisionModel>("decision")
}
