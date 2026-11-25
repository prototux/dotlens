package net.prototux.nothingeven.core.features.conversate.eval

import net.prototux.nothingeven.core.device.conversate.CueKind
import net.prototux.nothingeven.core.features.configName
import net.prototux.nothingeven.core.features.conversate.engine.CueEngine
import net.prototux.nothingeven.core.features.conversate.engine.CueRequest
import net.prototux.nothingeven.core.features.conversate.engine.EngineConfig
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

/**
 * Replays an [EvalTranscript] through the real [CueEngine] gates with the rules or a decision model, and measures
 * what a wearer would have seen (PLAN §6): cue precision, stale drops, cards per minute. The cue text is not
 * written: each request is answered after [EvalTranscript.answerLatency] with its trigger words as the title, so
 * the staleness and dedup gates see a realistic timeline. A model is asked once for all windows, in batches
 * (Laya `/v1/systemone/batch`), with each window's transcript tail; recent cues are not part of that state.
 *
 * The CLI hook for the integrator: `ConversateEval.run(EvalTranscript.parse(file), model)` and print
 * [EvalReport.toText] (or [EvalReport.toJson] for the A/B records).
 */
object ConversateEval {
    suspend fun run(
        transcript: EvalTranscript,
        model: DecisionModel? = null,
        config: EngineConfig = EngineConfig(),
        minConfidence: Double = DEFAULT_MIN_CONFIDENCE,
    ): EvalReport {
        val (verdicts, failure) = verdicts(transcript, model, config, minConfidence)
        val replay = Replay(transcript, config, verdicts)
        return replay.run(model?.id ?: RulesDecisionModel.ID, failure)
    }

    /** One verdict per segment; the rules stand in for all of them when the model fails (reported). */
    private suspend fun verdicts(
        t: EvalTranscript,
        model: DecisionModel?,
        config: EngineConfig,
        minConfidence: Double,
    ): Pair<List<Verdict>, String?> {
        val rules = RulesDecisionModel(config.minWords)
        val segments = t.segments.map { it.text }
        val modelAnswers: List<Map<String, Answer>>
        var failure: String? = null
        if (model == null || model.id == RulesDecisionModel.ID) {
            modelAnswers = segments.map { emptyMap() }
        } else {
            val states = segments.indices.map { i -> CueWindow(segments[i], context(segments, i, config.contextWords)).toState() }
            when (val r = model.decideBatch(states, CueQuestions.all)) {
                is ProviderResult.Ok -> modelAnswers = r.value
                is ProviderResult.Failed -> {
                    failure = r.error.message
                    modelAnswers = segments.map { emptyMap() }
                }
            }
        }
        val decidedBy = if (failure == null) model?.id ?: RulesDecisionModel.ID else RulesDecisionModel.ID
        val verdicts = segments.mapIndexed { i, text ->
            Verdicts.combine(modelAnswers.getOrElse(i) { emptyMap() }, rules.answers(text), RuleSignals.candidates(text, config.minWords), text, minConfidence, decidedBy)
        }
        return verdicts to failure
    }

    /** The engine's slice: the transcript tail up to segment [i], whole segments, capped at [words]. */
    private fun context(segments: List<String>, i: Int, words: Int): String {
        val out = ArrayDeque<String>()
        var total = 0
        for (j in i downTo 0) {
            val n = RuleSignals.wordCount(segments[j])
            if (out.isNotEmpty() && total + n > words) break
            out.addFirst(segments[j])
            total += n
        }
        return out.joinToString(" ")
    }

    /** Laya's `answer_confidence` floor, as the feature's default. */
    const val DEFAULT_MIN_CONFIDENCE = 0.6

    private class Pending(val request: CueRequest, val segment: Int, val readyAt: Duration)

    /** The timeline: segments and pauses in time order, with each cue landing [EvalTranscript.answerLatency] later. */
    private class Replay(private val t: EvalTranscript, config: EngineConfig, private val verdicts: List<Verdict>) {
        private val engine = CueEngine(config)
        private val cards = mutableListOf<EvalCard>()
        private var pending: Pending? = null
        private var lastSegment = -1

        fun run(model: String, failure: String?): EvalReport {
            val events = t.segments.mapIndexed { i, s -> s.at to i } + t.pauses.map { it.at to PAUSE }
            var pause = 0
            for ((at, index) in events.sortedWith(compareBy<Pair<Duration, Int>>({ it.first }, { if (it.second == PAUSE) 1 else 0 }))) {
                land(at)
                if (index == PAUSE) {
                    val p = t.pauses[pause++]
                    engine.onSilence(p.silence, at)?.let { pending = Pending(it, lastSegment, at + t.answerLatency) }
                } else {
                    segment(index, at)
                }
            }
            land(Duration.INFINITE)
            val stats = engine.stats()
            return EvalReport(
                name = t.name,
                model = model,
                modelFailure = failure,
                segments = t.segments.size,
                labelled = t.segments.count { it.label != EvalTranscript.NONE },
                cards = cards.toList(),
                staleDrops = stats.staleDrops,
                minutes = minutes(),
            )
        }

        private fun segment(i: Int, at: Duration) {
            lastSegment = i
            val window = engine.hear(t.segments[i].text, at).window ?: return
            engine.decided(window, verdicts[i], at).ask?.let { pending = Pending(it, i, at + t.answerLatency) }
        }

        /** Every cue due by [now] lands, or is dropped when the talk moved on meanwhile. */
        private fun land(now: Duration) {
            val p = pending ?: return
            if (p.readyAt > now) return
            pending = null
            if (engine.stale(p.request)) {
                engine.dropStale()
                return
            }
            val title = p.request.trigger.joinToString(" ")
            engine.accept(p.request.kind, title, title, p.readyAt)
            val label = t.segments.getOrNull(p.segment)?.label ?: EvalTranscript.NONE
            cards += EvalCard(p.readyAt, p.segment, labelOf(p.request.kind), label, p.request.decidedBy)
        }

        private fun minutes(): Double {
            val first = t.segments.firstOrNull()?.at ?: return 0.0
            val last = (t.segments.map { it.at } + t.pauses.map { it.at }).maxOrNull() ?: first
            return ((last - first).inWholeMilliseconds / 60_000.0).coerceAtLeast(MIN_MINUTES)
        }
    }

    /** The eval label of a cue kind (`fact_check`, `question`, ...). */
    fun labelOf(kind: CueKind): String = kind.configName()

    private const val PAUSE = -1

    /** A one-segment transcript still counts as a second, not as zero minutes. */
    private const val MIN_MINUTES = 1.0 / 60
}
