package net.prototux.dotlens.core.data.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// P5 sections the Translate, Transcribe and Teleprompt screens persist (D25). New sections decode from a
// schema-2 file with their defaults, so no migration step.

/**
 * Translate's language pair as ISO 639-1 codes (`auto` for the source). v1 kept these in `[translate]` next to
 * the endpoint, as names ("English"); here `[translate]` stays an endpoint section.
 */
@Serializable
data class TranslationConfig(
    @SerialName("source_lang") val sourceLang: String = "auto",
    @SerialName("target_lang") val targetLang: String = "en",
    @SerialName("show_original") val showOriginal: Boolean = true,
)

@Serializable
data class TranscribeConfig(
    /** ISO 639-1 code or `auto`. */
    val language: String = "auto",
    @SerialName("save_to_notes") val saveToNotes: Boolean = false,
)

/** v1 keys (`TeleprompterCfg`): [mode] `manual`, `auto` or `ai`; [wpm] the auto-scroll speed. */
@Serializable
data class TeleprompterConfig(
    val mode: String = "manual",
    val wpm: Int = 140,
)

/** The live brief, an experiment beside `[conversate]`: off until [enabled], unlike the `[features]` apps. */
@Serializable
data class BriefConfig(
    val enabled: Boolean = false,
    /** ISO 639-1 code or `auto`. */
    val language: String = "auto",
    /** Seconds between two updates of the brief while people talk: fewer calls, or a fresher page. */
    @SerialName("update_interval_s") val updateIntervalS: Int = 20,
    @SerialName("save_to_notes") val saveToNotes: Boolean = false,
)
