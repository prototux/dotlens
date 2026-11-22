package net.prototux.nothingeven.core.features.translate

import net.prototux.nothingeven.core.device.LanguagePair
import net.prototux.nothingeven.core.device.TranslateLanguage
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.configName
import net.prototux.nothingeven.core.features.configNames
import net.prototux.nothingeven.core.features.fromConfigName
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import net.prototux.nothingeven.core.providers.translate.TranslateLanguages

/** Who translates (decision D32): the user's LLM or a LibreTranslate server; config names `llm`, `libretranslate`. */
enum class TranslateBackend { Llm, Libretranslate }

/**
 * `[features.translate]`, validated. Languages are ISO 639-1 codes; [source] may be [AUTO]. [languages] is what
 * the glasses' picker offers (v1 `translate.languages`, its built-in list when empty).
 */
data class TranslateSettings(
    val backend: TranslateBackend = TranslateBackend.Llm,
    val source: String = AUTO,
    val target: String = "en",
    val languages: List<String> = DEFAULT_LANGUAGES,
    val showOriginal: Boolean = true,
) {
    /** The glasses' keys: upper-case codes, `AUTO` (v1 `pair()`). */
    val pair: LanguagePair get() = LanguagePair(key(source), key(target))

    /** The picker: Auto first, then [languages] by name (v1 `lang_list()`). */
    val picker: List<TranslateLanguage>
        get() = listOf(TranslateLanguage(LanguagePair.AUTO, "Auto")) +
            (languages - AUTO).distinct().map { TranslateLanguage(key(it), TranslateLanguages.name(it) ?: it) }

    companion object {
        const val AUTO = "auto"
        val DEFAULT_LANGUAGES: List<String> = TranslateLanguages.ALL.map { it.first }

        fun key(code: String): String = if (code == AUTO) LanguagePair.AUTO else code.uppercase()

        /** A glasses key back to a code. */
        fun code(key: String): String = if (key.equals(LanguagePair.AUTO, ignoreCase = true)) AUTO else key.lowercase()
    }
}

object TranslateConfigs {
    const val PROVIDER = "provider"
    const val SOURCE = "source_lang"
    const val TARGET = "target_lang"
    const val LANGUAGES = "languages"
    const val SHOW_ORIGINAL = "show_original"

    val schema = SettingsSchema(
        listOf(
            Feature.enabledField(default = true),
            SettingField(
                PROVIDER, SettingType.Choice, "Translated by",
                default = SettingValue.Text(TranslateBackend.Llm.configName()), choices = configNames<TranslateBackend>(),
            ),
            SettingField(SOURCE, SettingType.Text, "From", default = SettingValue.Text(TranslateSettings.AUTO)),
            SettingField(TARGET, SettingType.Text, "To", default = SettingValue.Text("en")),
            SettingField(
                LANGUAGES, SettingType.TextList, "Languages on the glasses",
                default = SettingValue.TextList(TranslateSettings.DEFAULT_LANGUAGES),
            ),
            SettingField(SHOW_ORIGINAL, SettingType.Flag, "Show the original", default = SettingValue.Flag(true)),
        ),
    )

    fun parse(v: SettingValues): TranslateSettings = TranslateSettings(
        backend = fromConfigName<TranslateBackend>(v.text(PROVIDER)) ?: TranslateBackend.Llm,
        source = v.text(SOURCE).trim().lowercase().ifEmpty { TranslateSettings.AUTO },
        target = v.text(TARGET).trim().lowercase().ifEmpty { "en" },
        languages = v.list(LANGUAGES).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.ifEmpty { TranslateSettings.DEFAULT_LANGUAGES },
        showOriginal = v.flag(SHOW_ORIGINAL),
    )
}
