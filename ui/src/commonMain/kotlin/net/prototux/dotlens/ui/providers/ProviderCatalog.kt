package net.prototux.dotlens.ui.providers

/** How the Providers screen sorts provider kinds into groups, and which apps use each kind. */
internal object ProviderCatalog {
    data class Group(val title: String, val kinds: List<String>)

    val GROUPS = listOf(
        Group("Voice", listOf("stt", "tts", "diarisation")),
        Group("AI and language", listOf("llm", "decision", "assistant", "translate", "search")),
        Group("Dashboard", listOf("weather", "news", "stocks", "calendar")),
        Group("Maps and routing", ProviderKinds.NAVIGATE),
        Group("Accounts and servers", listOf(ProviderKinds.CALDAV_ACCOUNT, ProviderKinds.TERMINAL, ProviderKinds.EVEN_ACCOUNT)),
    )

    /** Kinds no group lists (a provider added later). */
    const val OTHER = "Other"

    /** From the app graph's `build(kind, ...)` calls (NativeAppsGraph, AssistantProviders) and D44. */
    private val USED_BY = mapOf(
        "stt" to listOf("Even AI", "Conversate", "Live brief", "Translate", "Transcribe", "Teleprompt", "Notes", "Terminal"),
        "tts" to listOf("Even AI"),
        "diarisation" to listOf("Conversate"),
        "llm" to listOf("Even AI", "Conversate", "Live brief", "Translate"),
        "decision" to listOf("Conversate"),
        "assistant" to listOf("Even AI"),
        "translate" to listOf("Translate"),
        "search" to listOf("Even AI"),
        "weather" to listOf("Dashboard"),
        "news" to listOf("Dashboard"),
        "stocks" to listOf("Dashboard"),
        "calendar" to listOf("Dashboard"),
        ProviderKinds.GEOCODER to listOf("Navigate"),
        ProviderKinds.ROUTER to listOf("Navigate"),
        ProviderKinds.MAP_TILES to listOf("Navigate"),
        ProviderKinds.CALDAV_ACCOUNT to listOf("Calendar", "Notes", "QuickList"),
        ProviderKinds.TERMINAL to listOf("Terminal"),
        ProviderKinds.EVEN_ACCOUNT to listOf("Firmware updates"),
    )

    fun usedBy(kind: String): String? = USED_BY[kind]?.let { "Used by ${it.joinToString()}" }

    fun group(kind: String): String = GROUPS.firstOrNull { kind in it.kinds }?.title ?: OTHER
}
