package net.prototux.nothingeven.core.data.config.conversate

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * `[conversate]`: v1's keys (evenapp v1 `python/eveng2/config.py` `ConversateCfg`, same names and defaults; the
 * decision-engine block is docs/CONVERSATE.md §5.7) plus the decision model, the knowledge base and the
 * insights. New keys decode with their defaults, so no migration step is needed.
 */
@Serializable
data class ConversateConfig(
    /** v1: cue cards on (the captions run either way). */
    val insights: Boolean = true,
    val captions: Boolean = true,
    @SerialName("cue_seconds") val cueSeconds: Int = 10,
    @SerialName("autostart_without_notes") val autostartWithoutNotes: Boolean = false,
    /** v1's pause watchdog period. */
    @SerialName("insight_every_s") val insightEveryS: Double = 1.0,
    /** Empty: the built-in prompt. */
    @SerialName("summary_prompt") val summaryPrompt: String = "",
    @SerialName("min_words") val minWords: Int = 12,
    @SerialName("min_chars_since_last") val minCharsSinceLast: Int = 90,
    @SerialName("min_interval_s") val minIntervalS: Double = 8.0,
    @SerialName("max_cues_per_min") val maxCuesPerMin: Double = 2.0,
    @SerialName("refractory_s") val refractoryS: Double = 10.0,
    @SerialName("dedup_ttl_s") val dedupTtlS: Double = 180.0,
    @SerialName("pause_ask_s") val pauseAskS: Double = 2.5,
    @SerialName("staleness_words") val stalenessWords: Int = 25,
    @SerialName("cue_context_words") val cueContextWords: Int = 320,
    /** `rules` (default), `laya` (self-hosted) or `jev` (hosted, opt-in); the server is a `decision` provider. */
    @SerialName("decision_model") val decisionModel: String = "rules",
    /** A model answer later than this falls back to the rules for that window. Ours. */
    @SerialName("decision_deadline_ms") val decisionDeadlineMs: Int = 800,
    /** Laya `answer_confidence` below this is ignored (never its plain `confidence`). Ours. */
    @SerialName("min_answer_confidence") val minAnswerConfidence: Double = 0.6,
    /** Mid-session summaries at most this often; 0 turns them off. Ours. */
    @SerialName("summary_every_s") val summaryEveryS: Int = 600,
    /** Prep notes, past sessions and the user's files feed the cues, with citations. */
    @SerialName("knowledge_base") val knowledgeBase: Boolean = true,
    /** Keep sessions in the database and the knowledge base. */
    @SerialName("save_sessions") val saveSessions: Boolean = true,
    /** Action items found after a session go to the QuickList. */
    @SerialName("action_items_to_quicklist") val actionItemsToQuickList: Boolean = true,
    /** The speech-to-text language for the session; empty lets the server detect it. */
    val language: String = "",
) {
    /** Every problem as `conversate.key: message`; empty when valid. */
    fun problems(): List<String> = buildList {
        fun rule(ok: Boolean, key: String, message: () -> String) {
            if (!ok) add("conversate.$key: ${message()}")
        }
        rule(decisionModel in DECISION_MODELS, "decision_model") { "'$decisionModel' is not one of $DECISION_MODELS" }
        rule(cueSeconds in 1..120, "cue_seconds") { "$cueSeconds is outside 1..120" }
        rule(decisionDeadlineMs in 50..10_000, "decision_deadline_ms") { "$decisionDeadlineMs is outside 50..10000" }
        rule(minAnswerConfidence in 0.0..1.0, "min_answer_confidence") { "$minAnswerConfidence is outside 0..1" }
        rule(summaryEveryS == 0 || summaryEveryS >= 60, "summary_every_s") { "$summaryEveryS: 0 (off) or at least 60" }
        rule(insightEveryS > 0.0, "insight_every_s") { "$insightEveryS must be positive" }
        rule(maxCuesPerMin > 0.0, "max_cues_per_min") { "$maxCuesPerMin must be positive" }
        listOf(
            "min_interval_s" to minIntervalS, "refractory_s" to refractoryS, "dedup_ttl_s" to dedupTtlS, "pause_ask_s" to pauseAskS,
        ).forEach { (key, v) -> rule(v >= 0.0, key) { "$v is negative" } }
        listOf(
            "min_words" to minWords, "min_chars_since_last" to minCharsSinceLast, "staleness_words" to stalenessWords,
            "cue_context_words" to cueContextWords,
        ).forEach { (key, v) -> rule(v >= 0, key) { "$v is negative" } }
    }

    companion object {
        val DECISION_MODELS = setOf("rules", "laya", "jev")
    }
}
