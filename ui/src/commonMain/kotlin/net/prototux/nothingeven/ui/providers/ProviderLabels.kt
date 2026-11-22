package net.prototux.nothingeven.ui.providers

import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.WidgetKind

/**
 * Display names for provider kinds and factories. `ProviderKind` and `ProviderFactory` carry ids only, so
 * known ids get a name here and anything else (a provider added later) a readable form of its id.
 */
internal object ProviderLabels {
    private val KINDS = mapOf(
        "llm" to "Language model (LLM)",
        "stt" to "Speech to text",
        "tts" to "Text to speech",
        "search" to "Web search",
        "assistant" to "Assistant server",
        "translate" to "Translation",
        "weather" to "Weather",
        "news" to "News",
        "stocks" to "Stocks",
        "calendar" to "Calendar",
        "decision" to "Conversate decision model",
        "diarisation" to "Speaker separation",
        ProviderKinds.GEOCODER to "Place search",
        ProviderKinds.ROUTER to "Route planner",
        ProviderKinds.MAP_TILES to "Map tiles",
        ProviderKinds.TERMINAL to "Terminal server",
        ProviderKinds.CALDAV_ACCOUNT to "CalDAV account",
        ProviderKinds.EVEN_ACCOUNT to "Even account (firmware)",
    )

    private val FACTORIES = mapOf(
        "open_meteo" to "Open-Meteo",
        "openweather" to "OpenWeatherMap",
        "rss" to "RSS feeds",
        "json" to "JSON endpoint",
        "ics" to "ICS feed",
        "phone" to "Phone calendar",
        "searxng" to "SearXNG",
        "openai" to "OpenAI-compatible",
        "lapin" to "lapin agent",
        "libretranslate" to "LibreTranslate",
        "llm" to "Your language model",
        "caldav" to "CalDAV",
        "openserp" to "OpenSERP",
        "stocks_proxy" to "Stocks proxy (self-hosted)",
        "nominatim" to "Nominatim",
        "laya" to "Laya",
        "jev" to "Jev",
        "even_terminal" to "even-terminal",
        "osrm" to "OSRM",
        "valhalla" to "Valhalla",
        "even" to "Pasted token and key",
    )

    fun kind(name: String): String = KINDS[name] ?: readable(name)

    fun factory(id: String): String = FACTORIES[id] ?: readable(id)

    /** `open_meteo` -> `Open meteo`. */
    private fun readable(id: String): String =
        id.replace('_', ' ').replace('-', ' ').trim().replaceFirstChar { it.uppercase() }.ifEmpty { id }

    /** The feature whose Even-cloud toggle governs Even-cloud implementations of this kind. */
    fun feature(kind: String): Feature = when {
        WidgetKind.entries.any { it.providerKindName == kind } -> Feature.Dashboard
        kind == "translate" -> Feature.Translate
        kind == ProviderKinds.TERMINAL -> Feature.Terminal
        kind == ProviderKinds.EVEN_ACCOUNT -> Feature.Firmware
        kind in ProviderKinds.NAVIGATE -> Feature.Navigate
        kind == "decision" || kind == "diarisation" -> Feature.Conversate
        else -> Feature.EvenAi
    }

    /** The dashboard widget that picks this kind's implementation, or null when the Providers screen does. */
    fun widget(kind: String): WidgetKind? = WidgetKind.entries.firstOrNull { it.providerKindName == kind }
}
