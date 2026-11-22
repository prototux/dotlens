package net.prototux.nothingeven.core.features.conversate.engine

import net.prototux.nothingeven.core.device.conversate.CueKind
import net.prototux.nothingeven.core.providers.decision.RuleSignals
import net.prototux.nothingeven.core.providers.decision.RulesDecisionModel
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The Conversate decision engine: which utterances are worth a model call, and what kind of cue to ask for.
 * Ported from evenapp v1 `python/eveng2/native/conversate_engine.py` (docs/CONVERSATE.md §5): the same eight
 * gates in the same order (disabled, back-off, in flight, min interval, rate limit, refractory, new content,
 * topic dedup), the silence path, staleness and the failure back-off. Pure and synchronous; [at] is time since
 * the session started.
 *
 * v1's single `feed` is split in two so a remote decision model can sit in the middle: [hear] runs the gates
 * and, when they pass, holds the request slot and returns a window; [decided] applies the model's [Verdict].
 * [feed] chains them with the rules, exactly as v1. Differences from v1: a stale answer does not count as a
 * model failure ([dropStale]), every skip sets [EngineStats.lastSkip], cards the wearer keeps closing at once
 * are muted ([DwellFeedback]), and with [allowPreempt] an urgent verdict may replace a card still on screen.
 */
class CueEngine(
    private val cfg: EngineConfig = EngineConfig(),
    private val dwell: DwellFeedback = DwellFeedback(),
    private val allowPreempt: Boolean = false,
) {
    private class Shown(val at: Duration, val kind: CueKind, val key: Set<String>, val title: String)

    private val rules = RulesDecisionModel(cfg.minWords)
    private val segments = mutableListOf<Pair<Duration, String>>()
    private var textLength = 0
    private var words = 0
    private var deciding: GatedWindow? = null
    private var inFlight: CueRequest? = null
    private val shown = mutableListOf<Shown>()
    private val delivered = ArrayDeque<Duration>()
    private var lastRequested: Duration? = null
    private var charsAtLastCue = 0
    private var failures = 0
    private var backoffUntil: Duration? = null
    private var staleDrops = 0
    private var lastSkip = ""

    /** Off: segments still build the transcript, but nothing is asked (the wearer switched cues off). */
    var enabled: Boolean = cfg.enabled

    /** Registers one final segment; a non-null [Heard.window] holds the request slot until [decided] or [abandon]. */
    fun hear(text: String, at: Duration): Heard {
        val t = text.trim()
        if (t.isEmpty()) return Heard("", null, skip("empty segment"))
        append(t, at)
        val reason = gate(at, refractory = true)
        val preemptOnly = reason == refractoryReason && allowPreempt && gate(at, refractory = false).isEmpty()
        if (reason.isNotEmpty() && !preemptOnly) return Heard(t, null, skip(reason))
        val window = GatedWindow(t, slice(), at, recentCues(at), preemptOnly)
        deciding = window
        return Heard(t, window, "")
    }

    /** The verdict on [window]; a request comes back when it names a kind that is not muted or a repeat. */
    fun decided(window: GatedWindow, verdict: Verdict, at: Duration): Decision {
        if (deciding != window) return Decision(window.segment, null, skip("the window was abandoned"))
        deciding = null
        val kind = verdict.kind ?: return Decision(window.segment, null, skip("nothing worth interrupting for yet"))
        val reason = when {
            window.preemptOnly && !verdict.urgent -> refractoryReason
            !verdict.urgent && dwell.muted(kind, at) -> "the wearer closes ${kind.name.lowercase()} cards at once"
            verdict.repeat || isDuplicate(kind, window.segment, window.at) -> "already covered by a recent cue"
            else -> null
        }
        if (reason != null) return Decision(window.segment, null, skip(reason))
        val request = CueRequest(kind, window.context, verdict.reason, verdict.trigger, window.at, verdict.decidedBy, window.segment)
        inFlight = request
        lastRequested = window.at
        lastSkip = ""
        return Decision(window.segment, request, "")
    }

    /** The decision itself failed or was cancelled: frees the slot. */
    fun abandon(window: GatedWindow) {
        if (deciding == window) deciding = null
    }

    /** v1 `feed`: [hear], then the rules' [Verdict]. */
    fun feed(text: String, at: Duration): Decision {
        val heard = hear(text, at)
        val window = heard.window ?: return Decision(heard.caption, null, heard.skip)
        return decided(window, rulesVerdict(window.segment), at)
    }

    fun rulesVerdict(segment: String): Verdict = Verdicts.combine(
        model = emptyMap(),
        rules = rules.answers(segment),
        candidates = RuleSignals.candidates(segment, cfg.minWords),
        segment = segment,
        minConfidence = 1.0,
        decidedBy = RulesDecisionModel.ID,
    )

    /**
     * The speaker stopped for [silence]. A pause right after a question (or a very short lead-in like "so,") means
     * somebody is waiting for an answer: then a [CueKind.Suggest] cue is useful, and it ignores the new-content gate.
     */
    fun onSilence(silence: Duration, at: Duration): CueRequest? {
        if (!enabled || inFlight != null || deciding != null || backingOff(at)) return null
        if (silence < cfg.pauseAsk || segments.isEmpty()) return null
        if (since(lastDelivered(), at) < cfg.refractory || rateLimited(at)) return null
        if (since(lastRequested, at) < cfg.minInterval) return null
        val last = segments.last().second
        val open = RuleSignals.endsWithQuestion(last) || RuleSignals.wordCount(last) <= SHORT_LEAD_IN
        if (!open) return null
        val request = CueRequest(
            CueKind.Suggest, slice(), "the conversation paused with a question open",
            RuleSignals.words(last).takeLast(TRIGGER_WORDS), at, RulesDecisionModel.ID, last,
        )
        inFlight = request
        lastRequested = at
        return request
    }

    /** A cue was produced and is now on the glasses. */
    fun accept(kind: CueKind, title: String, text: String, at: Duration) {
        inFlight = null
        delivered.addLast(at)
        charsAtLastCue = textLength
        shown += Shown(at, kind, RuleSignals.topicKey(title.ifBlank { text }), title)
        failures = 0
    }

    /** The model call failed or saw nothing useful; two in a row back off 20 s, doubling to 5 min. */
    fun reject(at: Duration) {
        inFlight = null
        failures++
        if (failures >= 2) {
            val seconds = min(MAX_BACKOFF_S, FIRST_BACKOFF_S * 2.0.pow(failures - 2))
            backoffUntil = at + seconds.seconds
        }
    }

    /** The answer came too late ([stale]); unlike v1 this is not the model's failure. */
    fun dropStale() {
        inFlight = null
        staleDrops++
        lastSkip = "the answer came after the conversation moved on"
    }

    /** True once more than [EngineConfig.stalenessWords] were spoken since [request] was made. */
    fun stale(request: CueRequest): Boolean =
        segments.filter { it.first >= request.askedAt }.sumOf { RuleSignals.wordCount(it.second) } > cfg.stalenessWords

    fun stats(): EngineStats = EngineStats(segments.size, words, shown.size, staleDrops, failures, inFlight?.kind, lastSkip)

    /** Titles of the cues shown within the dedup window, newest last: what the decision model compares with. */
    fun recentCues(at: Duration): List<String> =
        shown.filter { at - it.at <= cfg.dedupTtl }.map { it.title }.filter { it.isNotBlank() }.takeLast(RECENT_CUES)

    private fun append(text: String, at: Duration) {
        textLength += if (segments.isEmpty()) text.length else text.length + 1
        segments += at to text
        words += RuleSignals.wordCount(text)
    }

    /** v1 `_gate`, in v1's order; [refractory] false skips the card-on-screen gate (for a preempt check). */
    private fun gate(at: Duration, refractory: Boolean): String = when {
        !enabled -> "insights disabled"
        backingOff(at) -> "backing off after model errors"
        inFlight != null || deciding != null -> "a cue request is already running"
        since(lastRequested, at) < cfg.minInterval -> "less than ${g(cfg.minInterval.inWholeMilliseconds / 1000.0)}s since the last request"
        rateLimited(at) -> "rate limit (${g(cfg.maxCuesPerMin)} cues/min)"
        refractory && since(lastDelivered(), at) < cfg.refractory -> refractoryReason
        shown.isNotEmpty() && textLength - charsAtLastCue < cfg.minCharsSinceLast -> "not enough new conversation since the last cue"
        else -> ""
    }

    private val refractoryReason: String get() = "a cue is still on screen (${g(cfg.refractory.inWholeMilliseconds / 1000.0)}s)"

    private fun skip(reason: String): String = reason.also { lastSkip = it }

    private fun backingOff(at: Duration): Boolean = backoffUntil?.let { at < it } == true

    private fun lastDelivered(): Duration? = delivered.lastOrNull()

    /** Infinite when [then] never happened, like v1's -1e9 start values. */
    private fun since(then: Duration?, at: Duration): Duration = then?.let { at - it } ?: Duration.INFINITE

    private fun rateLimited(at: Duration): Boolean {
        while (delivered.isNotEmpty() && at - delivered.first() >= RATE_WINDOW) delivered.removeFirst()
        return delivered.size >= cfg.maxCuesPerMin
    }

    /** Tail of the transcript, whole segments only, capped at [EngineConfig.contextWords]. */
    private fun slice(): String {
        val out = ArrayDeque<String>()
        var total = 0
        for ((_, seg) in segments.asReversed()) {
            val n = RuleSignals.wordCount(seg)
            if (out.isNotEmpty() && total + n > cfg.contextWords) break
            out.addFirst(seg)
            total += n
        }
        return out.joinToString(" ")
    }

    /** v1 `_is_duplicate`: a cue of the same kind within the dedup window sharing three of the first 14 words. */
    private fun isDuplicate(kind: CueKind, text: String, at: Duration): Boolean {
        val key = RuleSignals.topicKey(text)
        if (key.isEmpty()) return false
        return shown.any { s ->
            at - s.at <= cfg.dedupTtl && s.kind == kind && s.key.isNotEmpty() && (key intersect s.key).size >= DUPLICATE_WORDS
        }
    }

    private companion object {
        const val SHORT_LEAD_IN = 6
        const val TRIGGER_WORDS = 6
        const val DUPLICATE_WORDS = 3
        const val RECENT_CUES = 5
        const val FIRST_BACKOFF_S = 20.0
        const val MAX_BACKOFF_S = 300.0
        val RATE_WINDOW: Duration = 60.seconds

        /** Python's `:g` for these values: `8` for 8.0, `2.5` for 2.5. */
        fun g(v: Double): String = if (v == floor(v) && v < 1e15) v.toLong().toString() else v.toString()
    }
}
