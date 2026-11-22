package net.prototux.nothingeven.core.providers.translate

import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult

interface TranslateProvider : Provider {
    /**
     * [source] `auto` (or null) lets the provider detect it; null [target] uses the provider's setting. Languages
     * are names ("French") or ISO 639-1 codes ("fr"); each provider converts to what its server wants.
     */
    suspend fun translate(text: String, source: String? = null, target: String? = null): ProviderResult<String>

    companion object Kind : ProviderKind<TranslateProvider>("translate")
}

/** Ported from evenapp v1 `backends/openai_compat.py` `_CODES`/`_lang_code`: a name or code -> ISO 639-1, or null. */
internal fun languageCode(lang: String): String? {
    val l = lang.trim()
    if (l.isEmpty()) return null
    if (l.length <= 3) return l.lowercase()
    return LANGUAGE_CODES[l.lowercase()]
}

/** The reverse, for prompts: "fr" -> "French"; names and unknown codes are kept as given. */
internal fun languageName(lang: String): String {
    val l = lang.trim()
    if (l.length > 3) return l
    return LANGUAGE_CODES.entries.firstOrNull { it.value == l.lowercase() }?.key?.replaceFirstChar { it.uppercase() } ?: l
}

private val LANGUAGE_CODES = mapOf(
    "english" to "en", "french" to "fr", "german" to "de", "spanish" to "es", "italian" to "it",
    "portuguese" to "pt", "dutch" to "nl", "japanese" to "ja", "chinese" to "zh", "korean" to "ko",
    "russian" to "ru", "arabic" to "ar", "polish" to "pl", "turkish" to "tr", "swedish" to "sv",
)

internal fun isAuto(lang: String?): Boolean = lang == null || lang.isBlank() || lang.equals("auto", ignoreCase = true)
