package net.prototux.nothingeven.core.device

import kotlinx.coroutines.flow.Flow

/** One entry of the device's language picker: [key] is what the device sends back when it is picked. */
data class TranslateLanguage(val key: String, val name: String)

/** Language keys of the device's picker; [AUTO] as the source lets the speech server detect it. */
data class LanguagePair(val source: String, val target: String) {
    companion object {
        const val AUTO = "AUTO"
    }
}

/** What the wearer did in the device's Translate app. */
sealed interface TranslateRequest {
    /** Opened from the device's menu (or another app), or resumed while no session ran. */
    data object Opened : TranslateRequest
    data object Paused : TranslateRequest
    data object Resumed : TranslateRequest
    data object Closed : TranslateRequest

    /** A language picked on the device; already acknowledged by the port. */
    data class LanguagePicked(val key: String) : TranslateRequest
}

/** The device's native live-translation app: the phone hears, translates and shows source and translation. */
interface TranslatePort : Port {
    val requests: Flow<TranslateRequest>

    /** Starts (or restarts) a session with [pair] current and [languages] in the device's picker. */
    suspend fun open(pair: LanguagePair, languages: List<TranslateLanguage>): PortResult

    /** One caption: [final] false is a growing line the next call replaces. */
    suspend fun result(source: String, translation: String, final: Boolean): PortResult

    suspend fun close(): PortResult

    companion object Key : PortKey<TranslatePort>("translate")
}
