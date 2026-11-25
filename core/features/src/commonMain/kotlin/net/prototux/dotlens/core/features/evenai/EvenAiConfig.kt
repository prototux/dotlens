package net.prototux.nothingeven.core.features.evenai

import net.prototux.nothingeven.core.device.EvenAiConfig
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.configName
import net.prototux.nothingeven.core.features.configNames
import net.prototux.nothingeven.core.features.evenai.backend.PipelineConfig
import net.prototux.nothingeven.core.features.evenai.suggest.SuggestionKind
import net.prototux.nothingeven.core.features.fromConfigName
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

enum class BackendChoice { Pipeline, Lapin, Offline }

/** What happens when the chosen backend's server cannot be reached (v1 `lapin_fallback`). */
enum class Fallback { Pipeline, Fail }

/** The `[features.even_ai]` table, validated. */
data class EvenAiSettings(
    val backend: BackendChoice = BackendChoice.Pipeline,
    val fallback: Fallback = Fallback.Pipeline,
    val wakeWord: Boolean = true,
    val autoExit: Duration = EvenAiConfigs.DEFAULT_AUTO_EXIT_S.seconds,
    val suggestions: Set<SuggestionKind> = EvenAiConfigs.DEFAULT_SOURCES,
    /** Our TTS reads answers that arrive without a voice; a backend's own voice (lapin `play_replies`) always plays. */
    val speakReplies: Boolean = false,
    val voiceIntents: Boolean = true,
    val historyTurns: Int = EvenAiConfigs.DEFAULT_HISTORY_TURNS,
    val systemPrompt: String = PipelineConfig.DEFAULT_PROMPT,
    /** Empty: no web search tool. Read by the app graph when it builds the search provider. */
    val searchEngineUrl: String = "",
) {
    val device: EvenAiConfig get() = EvenAiConfig(wakeWord, autoExit)
}

/**
 * Keys follow the UI's `EvenAiSettings` (ui/model): `backend`, `suggestion_sources`, `auto_exit_s`,
 * `search_engine_url`; the others are v1's `[even_ai]` options.
 */
object EvenAiConfigs {
    const val BACKEND = "backend"
    const val FALLBACK = "fallback"
    const val WAKE_WORD = "wake_word"
    const val AUTO_EXIT_S = "auto_exit_s"
    const val SUGGESTION_SOURCES = "suggestion_sources"
    const val SPEAK_REPLIES = "speak_replies"
    const val VOICE_INTENTS = "voice_intents"
    const val HISTORY_TURNS = "history_turns"
    const val SYSTEM_PROMPT = "system_prompt"
    const val SEARCH_ENGINE_URL = "search_engine_url"

    /** The UI's default (ui/model `EvenAiSettings.DEFAULT_AUTO_EXIT_S`, ours). */
    const val DEFAULT_AUTO_EXIT_S = 30

    /** v1 `llm.history_turns`-style context: earlier turns of the session sent to the model. Ours. */
    const val DEFAULT_HISTORY_TURNS = 4

    /** Notification texts stay off the home screen until the user turns them on (the UI's default). */
    val DEFAULT_SOURCES: Set<SuggestionKind> = SuggestionKind.entries.toSet() - SuggestionKind.Notifications

    val schema = SettingsSchema(
        listOf(
            Feature.enabledField(default = true),
            choice(BACKEND, "Backend", BackendChoice.Pipeline),
            choice(FALLBACK, "When the server is down", Fallback.Pipeline),
            flag(WAKE_WORD, "\"Hey Even\" wake word", true),
            SettingField(
                AUTO_EXIT_S, SettingType.Integer, "Close after (s)",
                default = SettingValue.Integer(DEFAULT_AUTO_EXIT_S.toLong()), range = 5.0..600.0,
            ),
            SettingField(
                SUGGESTION_SOURCES, SettingType.TextList, "Suggestions from",
                default = SettingValue.TextList(DEFAULT_SOURCES.map { it.configName() }), choices = configNames<SuggestionKind>(),
            ),
            flag(SPEAK_REPLIES, "Speak answers", false),
            flag(VOICE_INTENTS, "Voice commands", true),
            SettingField(
                HISTORY_TURNS, SettingType.Integer, "Earlier turns sent to the model",
                default = SettingValue.Integer(DEFAULT_HISTORY_TURNS.toLong()), range = 0.0..20.0,
            ),
            SettingField(SYSTEM_PROMPT, SettingType.Text, "System prompt", default = SettingValue.Text(PipelineConfig.DEFAULT_PROMPT)),
            SettingField(SEARCH_ENGINE_URL, SettingType.Text, "Search engine URL", default = SettingValue.Text("")),
        ),
    )

    fun parse(v: SettingValues): EvenAiSettings = EvenAiSettings(
        backend = fromConfigName<BackendChoice>(v.text(BACKEND)) ?: BackendChoice.Pipeline,
        fallback = fromConfigName<Fallback>(v.text(FALLBACK)) ?: Fallback.Pipeline,
        wakeWord = v.flag(WAKE_WORD),
        autoExit = v.int(AUTO_EXIT_S).seconds,
        suggestions = v.list(SUGGESTION_SOURCES).mapNotNull { fromConfigName<SuggestionKind>(it) }.toSet(),
        speakReplies = v.flag(SPEAK_REPLIES),
        voiceIntents = v.flag(VOICE_INTENTS),
        historyTurns = v.int(HISTORY_TURNS).toInt(),
        systemPrompt = v.text(SYSTEM_PROMPT).ifBlank { PipelineConfig.DEFAULT_PROMPT },
        searchEngineUrl = v.text(SEARCH_ENGINE_URL).trim(),
    )

    private inline fun <reified E : Enum<E>> choice(key: String, label: String, default: E) =
        SettingField(key, SettingType.Choice, label, default = SettingValue.Text(default.configName()), choices = configNames<E>())

    private fun flag(key: String, label: String, default: Boolean) =
        SettingField(key, SettingType.Flag, label, default = SettingValue.Flag(default))
}
