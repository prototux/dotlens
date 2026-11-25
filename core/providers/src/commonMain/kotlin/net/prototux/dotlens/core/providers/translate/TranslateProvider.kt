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
    return TranslateLanguages.name(l) ?: l
}

private val LANGUAGE_CODES: Map<String, String> = TranslateLanguages.ALL.associate { (code, name) -> name.lowercase() to code }

/**
 * Languages by ISO 639-1 code and English name: v1's on-glasses picker list (`native/translate.py`
 * `DEFAULT_LANGUAGES`) plus Ukrainian. Both providers take any of them; whether a server knows each is its own.
 */
object TranslateLanguages {
    val ALL: List<Pair<String, String>> = listOf(
        "en" to "English", "zh" to "Chinese", "fr" to "French", "de" to "German", "es" to "Spanish",
        "it" to "Italian", "pt" to "Portuguese", "nl" to "Dutch", "ja" to "Japanese", "ko" to "Korean",
        "ru" to "Russian", "ar" to "Arabic", "hi" to "Hindi", "tr" to "Turkish", "pl" to "Polish",
        "sv" to "Swedish", "da" to "Danish", "fi" to "Finnish", "cs" to "Czech", "el" to "Greek",
        "he" to "Hebrew", "th" to "Thai", "vi" to "Vietnamese", "id" to "Indonesian", "uk" to "Ukrainian",
    )

    /** The English name of [code] ("fr" -> "French"), null when unknown. */
    fun name(code: String): String? = ALL.firstOrNull { it.first == code.trim().lowercase() }?.second
}

internal fun isAuto(lang: String?): Boolean = lang == null || lang.isBlank() || lang.equals("auto", ignoreCase = true)
