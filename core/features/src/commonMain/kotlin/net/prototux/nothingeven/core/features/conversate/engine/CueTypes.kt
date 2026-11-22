package net.prototux.nothingeven.core.features.conversate.engine

import net.prototux.nothingeven.core.device.conversate.CueKind
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The decision engine's thresholds: evenapp v1 `ConversateEngine.__init__` defaults (docs/CONVERSATE.md §5.7). */
data class EngineConfig(
    /** One segment this long justifies a hint on its own. */
    val minWords: Int = 12,
    /** Transcript growth since the last cue before asking again. */
    val minCharsSinceLast: Int = 90,
    /** Never ask the model more often than this. */
    val minInterval: Duration = 8.seconds,
    /** Hard cap on interruptions. */
    val maxCuesPerMin: Double = 2.0,
    /** A cue is still on screen: stay quiet. */
    val refractory: Duration = 10.seconds,
    /** No second cue about the same thing for this long. */
    val dedupTtl: Duration = 180.seconds,
    /** Silence that means "somebody waits for an answer". */
    val pauseAsk: Duration = 2.5.seconds,
    /** Drop a cue once the talk moved this many words past the question. */
    val stalenessWords: Int = 25,
    /** Transcript tail handed to the models, in whole segments. */
    val contextWords: Int = 320,
    /** Off: captions only. */
    val enabled: Boolean = true,
)

/** A window that passed the session gates and waits for a [Verdict]. [preemptOnly]: only an urgent verdict may interrupt the card on screen. */
data class GatedWindow(
    val segment: String,
    val context: String,
    val at: Duration,
    val recentCues: List<String>,
    val preemptOnly: Boolean = false,
)

/** Something the engine wants the cue writer to answer about. */
data class CueRequest(
    val kind: CueKind,
    /** The transcript tail to reason over. */
    val context: String,
    /** Why this is worth interrupting for (logged, shown in the app). */
    val reason: String,
    val trigger: List<String>,
    val askedAt: Duration,
    /** `rules`, `laya`, `jev`, or `rules (laya down)` after a fallback. */
    val decidedBy: String,
    /** The newest segment, for the knowledge-base search. */
    val segment: String,
)

/** The caption (always) and, when the gates and the verdict allow it, a request. [skip] says why not. */
data class Decision(val caption: String, val ask: CueRequest? = null, val skip: String = "")

/** What [CueEngine.hear] made of a segment: a window to decide on, or why not. */
data class Heard(val caption: String, val window: GatedWindow?, val skip: String)

/** v1 `stats()` plus the stale drops; the app shows it, so "why no cue?" has an answer. */
data class EngineStats(
    val segments: Int = 0,
    val words: Int = 0,
    val cues: Int = 0,
    val staleDrops: Int = 0,
    val failures: Int = 0,
    val inFlight: CueKind? = null,
    val lastSkip: String = "",
)
