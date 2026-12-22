package net.prototux.dotlens.ui.model

/** ISO 639-1 [code] (LibreTranslate's form); the LLM translator gets [name]. */
data class Language(val code: String, val name: String)

object Languages {
    const val AUTO = "auto"

    /** Ours: a common subset both LibreTranslate and an LLM handle; the glasses' own picker list is unverified. */
    val ALL: List<Language> = listOf(
        Language("en", "English"), Language("fr", "French"), Language("de", "German"), Language("es", "Spanish"),
        Language("it", "Italian"), Language("pt", "Portuguese"), Language("nl", "Dutch"), Language("pl", "Polish"),
        Language("cs", "Czech"), Language("sv", "Swedish"), Language("da", "Danish"), Language("fi", "Finnish"),
        Language("el", "Greek"), Language("tr", "Turkish"), Language("uk", "Ukrainian"), Language("ru", "Russian"),
        Language("ar", "Arabic"), Language("hi", "Hindi"), Language("ja", "Japanese"), Language("ko", "Korean"),
        Language("zh", "Chinese"),
    )

    /** "Detect" for [AUTO], the name for a known code, else the code itself (hand-edited config). */
    fun label(code: String): String = if (code == AUTO) "Detect" else ALL.firstOrNull { it.code == code }?.name ?: code
}

data class TranslateSettings(
    /** [Languages.AUTO] or a code of [Languages.ALL]. */
    val sourceLanguage: String = Languages.AUTO,
    val targetLanguage: String = "en",
    /** Show the original line above the translation on the glasses (v1 `show_original`). */
    val showOriginal: Boolean = true,
)

/** The live brief's settings; its switch is [Feature.Brief]. */
data class BriefSettings(
    val language: String = Languages.AUTO,
    /** Seconds between two updates of the brief while people talk. */
    val intervalSeconds: Int = 20,
    /** Save each finished talk as a note. */
    val saveToNotes: Boolean = false,
) {
    companion object {
        val INTERVALS = listOf(10, 20, 30, 60)
    }
}

data class TranscribeSettings(
    /** The language the speech-to-text provider is told, or [Languages.AUTO]. */
    val language: String = Languages.AUTO,
    /** Save each finished transcript as a note too. */
    val saveToNotes: Boolean = false,
)
