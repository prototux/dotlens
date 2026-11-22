package net.prototux.nothingeven.ui.graph.live

import net.prototux.nothingeven.core.data.config.conversate.ConversateConfig
import net.prototux.nothingeven.core.features.conversate.ConversateConfigs
import net.prototux.nothingeven.core.features.conversate.ConversateSettings
import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.core.providers.settings.SettingValue

/**
 * `[conversate]` (D25) -> the Conversate feature's settings. Values outside the feature's ranges are clamped, so a
 * hand-edited file degrades one setting instead of disabling the feature. An empty summary prompt is left out
 * (the feature's built-in one applies).
 */
internal fun conversateValues(c: ConversateConfig): Map<String, SettingValue> = buildMap {
    put(ConversateConfigs.INSIGHTS, SettingValue.Flag(c.insights))
    put(ConversateConfigs.CAPTIONS, SettingValue.Flag(c.captions))
    put(ConversateConfigs.CUE_SECONDS, int(c.cueSeconds, 1, 120))
    put(ConversateConfigs.AUTOSTART, SettingValue.Flag(c.autostartWithoutNotes))
    put(ConversateConfigs.INSIGHT_EVERY_S, real(c.insightEveryS, 0.2, 10.0))
    c.summaryPrompt.takeIf { it.isNotBlank() }?.let { put(ConversateConfigs.SUMMARY_PROMPT, SettingValue.Text(it)) }
    put(ConversateConfigs.MIN_WORDS, int(c.minWords, 1, 200))
    put(ConversateConfigs.MIN_CHARS, int(c.minCharsSinceLast, 0, 5000))
    put(ConversateConfigs.MIN_INTERVAL_S, real(c.minIntervalS, 0.0, 600.0))
    put(ConversateConfigs.MAX_CUES_PER_MIN, real(c.maxCuesPerMin, 0.1, 30.0))
    put(ConversateConfigs.REFRACTORY_S, real(c.refractoryS, 0.0, 120.0))
    put(ConversateConfigs.DEDUP_TTL_S, real(c.dedupTtlS, 0.0, 3600.0))
    put(ConversateConfigs.PAUSE_ASK_S, real(c.pauseAskS, 0.5, 30.0))
    put(ConversateConfigs.STALENESS_WORDS, int(c.stalenessWords, 1, 500))
    put(ConversateConfigs.CONTEXT_WORDS, int(c.cueContextWords, 20, 4000))
    if (c.decisionModel in ConversateConfigs.DECISION_MODELS) put(ConversateConfigs.DECISION_MODEL, SettingValue.Text(c.decisionModel))
    put(ConversateConfigs.DECISION_DEADLINE_MS, int(c.decisionDeadlineMs, 50, 10_000))
    put(ConversateConfigs.MIN_ANSWER_CONFIDENCE, real(c.minAnswerConfidence, 0.0, 1.0))
    put(ConversateConfigs.SUMMARY_EVERY_S, int(c.summaryEveryS, 0, 86_400))
    put(ConversateConfigs.KNOWLEDGE_BASE, SettingValue.Flag(c.knowledgeBase))
    put(ConversateConfigs.SAVE_SESSIONS, SettingValue.Flag(c.saveSessions))
    put(ConversateConfigs.ACTION_ITEMS, SettingValue.Flag(c.actionItemsToQuickList))
    put(ConversateConfigs.LANGUAGE, SettingValue.Text(c.language))
}

private fun int(v: Int, min: Int, max: Int) = SettingValue.Integer(v.coerceIn(min, max).toLong())

private fun real(v: Double, min: Double, max: Double) = SettingValue.Real(v.coerceIn(min, max))

/** `[conversate]` as the feature reads it (`ne conversate-eval`); the defaults when the section is invalid. */
fun ConversateConfig.featureSettings(): ConversateSettings =
    (ConversateConfigs.schema.resolve(conversateValues(this)) as? SchemaResult.Valid)?.let { ConversateConfigs.parse(it.values) } ?: ConversateSettings()
