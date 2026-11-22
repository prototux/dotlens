package net.prototux.nothingeven.core.features.conversate

import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.conversate.engine.EngineConfig
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The `[features.conversate]` values, validated. Keys and defaults follow `[conversate]` in config.toml. */
data class ConversateSettings(
    val cues: Boolean = true,
    val captions: Boolean = true,
    val cueDuration: Duration = 10.seconds,
    val autostartWithoutNotes: Boolean = false,
    val pauseWatch: Duration = 1.seconds,
    val summaryPrompt: String = Prompts.SUMMARY,
    val engine: EngineConfig = EngineConfig(),
    /** `rules`, `laya` or `jev`. */
    val decisionModel: String = RULES,
    val decisionDeadline: Duration = 800.milliseconds,
    val minAnswerConfidence: Double = 0.6,
    /** Zero: no mid-session summaries. */
    val summaryEvery: Duration = 600.seconds,
    val knowledgeBase: Boolean = true,
    val saveSessions: Boolean = true,
    val actionItemsToQuickList: Boolean = true,
    val language: String = "",
) {
    companion object {
        const val RULES = "rules"
    }
}

object ConversateConfigs {
    const val INSIGHTS = "insights"
    const val CAPTIONS = "captions"
    const val CUE_SECONDS = "cue_seconds"
    const val AUTOSTART = "autostart_without_notes"
    const val INSIGHT_EVERY_S = "insight_every_s"
    const val SUMMARY_PROMPT = "summary_prompt"
    const val MIN_WORDS = "min_words"
    const val MIN_CHARS = "min_chars_since_last"
    const val MIN_INTERVAL_S = "min_interval_s"
    const val MAX_CUES_PER_MIN = "max_cues_per_min"
    const val REFRACTORY_S = "refractory_s"
    const val DEDUP_TTL_S = "dedup_ttl_s"
    const val PAUSE_ASK_S = "pause_ask_s"
    const val STALENESS_WORDS = "staleness_words"
    const val CONTEXT_WORDS = "cue_context_words"
    const val DECISION_MODEL = "decision_model"
    const val DECISION_DEADLINE_MS = "decision_deadline_ms"
    const val MIN_ANSWER_CONFIDENCE = "min_answer_confidence"
    const val SUMMARY_EVERY_S = "summary_every_s"
    const val KNOWLEDGE_BASE = "knowledge_base"
    const val SAVE_SESSIONS = "save_sessions"
    const val ACTION_ITEMS = "action_items_to_quicklist"
    const val LANGUAGE = "language"

    val DECISION_MODELS = listOf(ConversateSettings.RULES, "laya", "jev")

    private val d = ConversateSettings()
    private val e = EngineConfig()

    val schema = SettingsSchema(
        listOf(
            Feature.enabledField(default = true),
            flag(INSIGHTS, "Cue cards", d.cues),
            flag(CAPTIONS, "Live captions", d.captions),
            int(CUE_SECONDS, "Card shown for (s)", d.cueDuration.inWholeSeconds, 1.0..120.0),
            flag(AUTOSTART, "Start without a prep note", d.autostartWithoutNotes),
            real(INSIGHT_EVERY_S, "Pause check every (s)", d.pauseWatch.inWholeMilliseconds / 1000.0, 0.2..10.0),
            SettingField(SUMMARY_PROMPT, SettingType.Text, "Summary prompt", default = SettingValue.Text(d.summaryPrompt)),
            int(MIN_WORDS, "Words that justify a hint", e.minWords.toLong(), 1.0..200.0),
            int(MIN_CHARS, "New characters between cues", e.minCharsSinceLast.toLong(), 0.0..5000.0),
            real(MIN_INTERVAL_S, "Seconds between requests", e.minInterval.inSeconds(), 0.0..600.0),
            real(MAX_CUES_PER_MIN, "Cues per minute at most", e.maxCuesPerMin, 0.1..30.0),
            real(REFRACTORY_S, "Quiet while a card is up (s)", e.refractory.inSeconds(), 0.0..120.0),
            real(DEDUP_TTL_S, "No repeat of a topic for (s)", e.dedupTtl.inSeconds(), 0.0..3600.0),
            real(PAUSE_ASK_S, "A pause that waits for an answer (s)", e.pauseAsk.inSeconds(), 0.5..30.0),
            int(STALENESS_WORDS, "Drop a late card after (words)", e.stalenessWords.toLong(), 1.0..500.0),
            int(CONTEXT_WORDS, "Transcript words sent", e.contextWords.toLong(), 20.0..4000.0),
            SettingField(
                DECISION_MODEL, SettingType.Choice, "Decision model",
                default = SettingValue.Text(d.decisionModel), choices = DECISION_MODELS,
                help = "rules (local), laya (your server) or jev (hosted by TypeSafe AI: transcript windows leave the device)",
            ),
            int(DECISION_DEADLINE_MS, "Model deadline (ms)", d.decisionDeadline.inWholeMilliseconds, 50.0..10_000.0),
            real(MIN_ANSWER_CONFIDENCE, "Least answer confidence", d.minAnswerConfidence, 0.0..1.0),
            int(SUMMARY_EVERY_S, "Summary every (s, 0 = off)", d.summaryEvery.inWholeSeconds, 0.0..86_400.0),
            flag(KNOWLEDGE_BASE, "Use the knowledge base", d.knowledgeBase),
            flag(SAVE_SESSIONS, "Keep sessions", d.saveSessions),
            flag(ACTION_ITEMS, "Action items to the QuickList", d.actionItemsToQuickList),
            SettingField(LANGUAGE, SettingType.Text, "Speech language", default = SettingValue.Text(d.language), help = "Empty = detect"),
        ),
    )

    fun parse(v: SettingValues): ConversateSettings = ConversateSettings(
        cues = v.flag(INSIGHTS),
        captions = v.flag(CAPTIONS),
        cueDuration = v.int(CUE_SECONDS).seconds,
        autostartWithoutNotes = v.flag(AUTOSTART),
        pauseWatch = (v.real(INSIGHT_EVERY_S) * 1000).toLong().milliseconds,
        summaryPrompt = v.text(SUMMARY_PROMPT).ifBlank { Prompts.SUMMARY },
        engine = EngineConfig(
            minWords = v.int(MIN_WORDS).toInt(),
            minCharsSinceLast = v.int(MIN_CHARS).toInt(),
            minInterval = v.real(MIN_INTERVAL_S).toDurationSeconds(),
            maxCuesPerMin = v.real(MAX_CUES_PER_MIN),
            refractory = v.real(REFRACTORY_S).toDurationSeconds(),
            dedupTtl = v.real(DEDUP_TTL_S).toDurationSeconds(),
            pauseAsk = v.real(PAUSE_ASK_S).toDurationSeconds(),
            stalenessWords = v.int(STALENESS_WORDS).toInt(),
            contextWords = v.int(CONTEXT_WORDS).toInt(),
            enabled = v.flag(INSIGHTS),
        ),
        decisionModel = v.text(DECISION_MODEL),
        decisionDeadline = v.int(DECISION_DEADLINE_MS).milliseconds,
        minAnswerConfidence = v.real(MIN_ANSWER_CONFIDENCE),
        summaryEvery = v.int(SUMMARY_EVERY_S).seconds,
        knowledgeBase = v.flag(KNOWLEDGE_BASE),
        saveSessions = v.flag(SAVE_SESSIONS),
        actionItemsToQuickList = v.flag(ACTION_ITEMS),
        language = v.text(LANGUAGE).trim(),
    )

    private fun Duration.inSeconds(): Double = inWholeMilliseconds / 1000.0

    private fun Double.toDurationSeconds(): Duration = (this * 1000).toLong().milliseconds

    private fun flag(key: String, label: String, default: Boolean) =
        SettingField(key, SettingType.Flag, label, default = SettingValue.Flag(default))

    private fun int(key: String, label: String, default: Long, range: ClosedFloatingPointRange<Double>) =
        SettingField(key, SettingType.Integer, label, default = SettingValue.Integer(default), range = range)

    private fun real(key: String, label: String, default: Double, range: ClosedFloatingPointRange<Double>) =
        SettingField(key, SettingType.Real, label, default = SettingValue.Real(default), range = range)
}
