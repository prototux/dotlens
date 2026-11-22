package net.prototux.nothingeven.ui.model

/** The self-hosted services the providers talk to (PLAN §2 :core:providers). API keys live in the SecretStore. */
enum class EndpointKind(val label: String, val hint: String) {
    Llm("LLM", "OpenAI-compatible base URL, e.g. http://host:8080/v1"),
    Stt("Speech to text", "OpenAI-compatible /audio/transcriptions base URL"),
    Tts("Text to speech", "OpenAI-compatible /audio/speech base URL"),
    Lapin("lapin agent", "WebSocket URL, e.g. wss://host/ws"),
    Search("Search", "SearXNG instance URL"),
    Weather("Weather", "Open-Meteo compatible URL"),
    News("News", "RSS or Atom feed URL"),
    Calendar("Calendar", "ICS feed or CalDAV collection URL"),
    Stocks("Stocks", "JSON quote endpoint URL"),
    Maps("Maps", "Nominatim / OSRM / tile server URL"),
    Translate("Translate", "LibreTranslate URL"),
}

data class Endpoint(val kind: EndpointKind, val url: String = "", val model: String = "")

object EndpointUrl {
    private val SCHEMES = listOf("http://", "https://", "ws://", "wss://")

    /** Null when [url] is usable, else what is wrong with it. Policy checks (Even cloud) are :core:net's. */
    fun problem(url: String): String? {
        val u = url.trim()
        if (u.isEmpty()) return "Enter a URL first"
        val scheme = SCHEMES.firstOrNull { u.startsWith(it, ignoreCase = true) }
            ?: return "The URL must start with http://, https://, ws:// or wss://"
        val host = u.substring(scheme.length).substringBefore('/').substringBefore('?').substringAfterLast('@')
        if (host.isEmpty() || host.startsWith(':')) return "The URL has no host"
        if (u.any { it.isWhitespace() }) return "The URL contains spaces"
        return null
    }
}
