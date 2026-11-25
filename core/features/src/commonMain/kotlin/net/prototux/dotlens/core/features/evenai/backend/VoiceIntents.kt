package net.prototux.nothingeven.core.features.evenai.backend

import net.prototux.nothingeven.core.device.CardApp

/** A question the pipeline answers with a device tool instead of the model. */
sealed interface VoiceIntent {
    data class Remember(val item: String) : VoiceIntent
    data class Navigate(val destination: String) : VoiceIntent
    data class Open(val app: CardApp) : VoiceIntent

    /** [level] 0-100, or a step up ([brighter]) or down. */
    data class Brightness(val level: Int?, val brighter: Boolean?) : VoiceIntent
}

/** English voice intents, ported from evenapp v1 `python/eveng2/native/even_ai.py` (`REMEMBER`, `NAVIGATE`, `OPEN`, `BRIGHT`). */
object VoiceIntents {
    private val REMEMBER = Regex(
        """^(?:please\s+)?(?:remember(?: to)?|remind me to|add|note(?: down)?|put)\s+(.+?)""" +
            """(?:\s+(?:to|on|in)\s+(?:my\s+)?(?:quick\s*list|to-?do(?: list)?|list|notes))?[.!]?$""",
        RegexOption.IGNORE_CASE,
    )
    private val NAVIGATE = Regex("""^(?:navigate|directions|take me|guide me|route)(?: me)?(?: to)?\s+(.+?)[.!?]?$""", RegexOption.IGNORE_CASE)
    private val OPEN = Regex(
        """^(?:open|start|launch|show)\s+(?:the\s+|my\s+)?(teleprompt(?:er)?|translat\w*|conversat\w*|quick\s*list|notifications?|navigat\w*)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val BRIGHT = Regex("""\bbrightness\b.*?\b(\d{1,3})\s*%?|\b(brighter|dimmer|darker)\b""", RegexOption.IGNORE_CASE)

    /** v1 order: remember, navigate, open, brightness. */
    fun match(question: String): VoiceIntent? {
        val q = question.trim()
        REMEMBER.find(q)?.let { return VoiceIntent.Remember(it.groupValues[1].trim()) }
        NAVIGATE.find(q)?.let { return VoiceIntent.Navigate(it.groupValues[1].trim()) }
        OPEN.find(q)?.let { return VoiceIntent.Open(appOf(it.groupValues[1].lowercase())) }
        BRIGHT.find(q)?.let { m ->
            val level = m.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
            val dir = m.groupValues[2].lowercase().takeIf { it.isNotEmpty() }
            return VoiceIntent.Brightness(level, dir?.let { it == "brighter" })
        }
        return null
    }

    private fun appOf(word: String): CardApp = when {
        word.startsWith("telepr") -> CardApp.Teleprompt
        word.startsWith("transl") -> CardApp.Translate
        word.startsWith("conver") -> CardApp.Conversate
        word.startsWith("quick") -> CardApp.QuickList
        word.startsWith("notif") -> CardApp.Notifications
        else -> CardApp.Navigate
    }
}
