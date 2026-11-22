package net.prototux.nothingeven.ui.model

/** Who answers the glasses' Even AI screen. Which ones a build can run is the graph's call (`Assistant.backends`). */
enum class AssistantBackendId(val label: String, val help: String) {
    Pipeline("Your servers", "Speech to text, LLM and text to speech from the Providers screen"),
    Lapin("lapin agent", "Your lapin agent answers and can use the glasses' device tools"),
    Offline("Offline", "On-device models; not available in this version yet"),
}

/** Where the Even AI home screen's suggestions come from (PLAN §4b); all generated on this device. */
enum class SuggestionSource(val label: String) {
    Calendar("Calendar"),
    QuickList("QuickList"),
    Notes("Notes"),
    Notifications("Notifications"),
    RecentTopics("Recent topics"),
}

data class EvenAiSettings(
    val backend: AssistantBackendId = AssistantBackendId.Pipeline,
    /** Notifications are off by default: their text would show on the glasses' home screen. */
    val suggestionSources: Set<SuggestionSource> = SuggestionSource.entries.toSet() - SuggestionSource.Notifications,
    /** 2.4.1 `EvenAIConfig.autoExitTimeoutS`. */
    val autoExitSeconds: Int = DEFAULT_AUTO_EXIT_S,
    /** The web search the assistant may use as a tool (2.4.1 "Search engine" setting); blank: no web search. */
    val searchEngineUrl: String = "",
) {
    fun withSource(source: SuggestionSource, on: Boolean): EvenAiSettings =
        copy(suggestionSources = if (on) suggestionSources + source else suggestionSources - source)

    companion object {
        /**
         * Ours: the official app's default and the range the firmware accepts are unverified on hardware
         * (even_ai.proto `EvenAIConfig.autoExitTimeoutS` = 6, DELTA_2.3.2_2.4.1.md §4 "Auto-exit").
         */
        const val DEFAULT_AUTO_EXIT_S = 30
        val AUTO_EXIT_CHOICES = listOf(10, 20, 30, 60, 120)
    }
}

/** What the search engine field accepts: blank (off) or an http(s) URL; null when fine. */
fun searchEngineProblem(url: String): String? {
    val u = url.trim()
    if (u.isEmpty()) return null
    if (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true)) {
        return "The search engine URL must start with http:// or https://"
    }
    return EndpointUrl.problem(u)
}
