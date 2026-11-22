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
 *
 * The engine's gates only space out cue *requests*, so without a limit here every final caption that decides
 * "no cue" would reach the model. The model is therefore asked at most once per [minInterval] and [budget]
 * times per session (one runner per session); windows in between, and every window once the budget is spent,
 * are decided by the rules (`decidedBy` says `rate` or `budget`).
 */
class DecisionRunner(
    private val model: DecisionModel?,
    private val minWords: Int,
    private val deadline: Duration,
    private val minConfidence: Double,
    private val now: () -> Duration,
    private val log: (String) -> Unit = {},
    private val downFor: Duration = DOWN_FOR,
    private val minInterval: Duration = MIN_INTERVAL,
    private val budget: Int = BUDGET,
) {
    private val rules = RulesDecisionModel(minWords)
    private var downUntil: Duration? = null
    private var lastAsked: Duration? = null

    /** Model calls made this session, at most [budget]. */
    var modelCalls = 0
        private set

    /** Windows the model did not answer in time or at all. */
    var fallbacks = 0
        private set

    val modelId: String get() = model?.id ?: RulesDecisionModel.ID

    suspend fun verdict(window: GatedWindow): Verdict {
        val m = model?.takeIf { it.id != RulesDecisionModel.ID } ?: return combine(window, emptyMap(), RulesDecisionModel.ID)
        val at = now()
        if (downUntil?.let { at < it } == true) return combine(window, emptyMap(), fallbackName(m, "down"))
        if (modelCalls >= budget) return combine(window, emptyMap(), fallbackName(m, "budget"))
        if (lastAsked?.let { at - it < minInterval } == true) return combine(window, emptyMap(), fallbackName(m, "rate"))
        lastAsked = at
        if (++modelCalls == budget) log("conversate: ${m.id} asked $budget times this session; the rules decide from now on")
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

        /** Ours: final captions come every few seconds; a question needs about one decision per sentence. */
        val MIN_INTERVAL: Duration = 2.seconds

        /** Ours: about 40 minutes of non-stop talk at [MIN_INTERVAL]; bounds a self-hosted model's (or a paid API's) load per session. */
        const val BUDGET: Int = 1200
    }
}
