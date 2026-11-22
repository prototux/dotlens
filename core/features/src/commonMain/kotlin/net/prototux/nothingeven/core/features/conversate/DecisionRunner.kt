package net.prototux.nothingeven.core.features.conversate

import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.features.conversate.engine.GatedWindow
import net.prototux.nothingeven.core.features.conversate.engine.Verdict
import net.prototux.nothingeven.core.features.conversate.engine.Verdicts
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.decision.Answer
import net.prototux.nothingeven.core.providers.decision.CueQuestions
import net.prototux.nothingeven.core.providers.decision.CueWindow
import net.prototux.nothingeven.core.providers.decision.DecisionModel
import net.prototux.nothingeven.core.providers.decision.RuleSignals
import net.prototux.nothingeven.core.providers.decision.RulesDecisionModel
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Asks the chosen [model] the [CueQuestions] about a window and turns the answers into a [Verdict]. The rules
 * answer instead when there is no model, when it misses the [deadline] (a cue must land while the
 * conversation can still use it), or for [downFor] after it failed; and per question when an answer is not
 * trusted. [now] is session time.
 */
class DecisionRunner(
    private val model: DecisionModel?,
    private val minWords: Int,
    private val deadline: Duration,
    private val minConfidence: Double,
    private val now: () -> Duration,
    private val log: (String) -> Unit = {},
    private val downFor: Duration = DOWN_FOR,
) {
    private val rules = RulesDecisionModel(minWords)
    private var downUntil: Duration? = null

    /** Windows the model did not answer in time or at all. */
    var fallbacks = 0
        private set

    val modelId: String get() = model?.id ?: RulesDecisionModel.ID

    suspend fun verdict(window: GatedWindow): Verdict {
        val m = model?.takeIf { it.id != RulesDecisionModel.ID } ?: return combine(window, emptyMap(), RulesDecisionModel.ID)
        if (downUntil?.let { now() < it } == true) return combine(window, emptyMap(), fallbackName(m, "down"))
        val state = CueWindow(window.segment, window.context, window.recentCues).toState()
        return when (val r = withTimeoutOrNull(deadline) { m.decide(state, CueQuestions.all) }) {
            null -> {
                fallbacks++
                combine(window, emptyMap(), fallbackName(m, "slow"))
            }
            is ProviderResult.Failed -> {
                fallbacks++
                if (downUntil == null) log("conversate: ${m.id} failed (${r.error.message}); the rules decide for $downFor")
                downUntil = now() + downFor
                combine(window, emptyMap(), fallbackName(m, "down"))
            }
            is ProviderResult.Ok -> {
                downUntil = null
                combine(window, r.value, m.id)
            }
        }
    }

    private fun combine(window: GatedWindow, answers: Map<String, Answer>, decidedBy: String): Verdict = Verdicts.combine(
        model = answers,
        rules = rules.answers(window.segment),
        candidates = RuleSignals.candidates(window.segment, minWords),
        segment = window.segment,
        minConfidence = minConfidence,
        decidedBy = decidedBy,
    )

    private fun fallbackName(m: DecisionModel, why: String) = "${RulesDecisionModel.ID} (${m.id} $why)"

    companion object {
        /** Ours: after a failure the rules decide this long before the model is tried again. */
        val DOWN_FOR: Duration = 30.seconds
    }
}
