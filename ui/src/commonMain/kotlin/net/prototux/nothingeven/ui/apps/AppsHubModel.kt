package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.SessionApp
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.shell.Route

/** One glasses app in the hub: [enabled] is its Settings > Features switch, [running] a session on the glasses now. */
data class AppTile(val route: Route, val feature: Feature, val blurb: String, val enabled: Boolean, val running: Boolean) {
    val status: String get() = when {
        !enabled -> "Off in Settings"
        running -> "Running"
        else -> blurb
    }
}

/** Every glasses app with its own screen, in the order the hub shows them. */
class AppsHubModel(graph: AppGraph, scope: CoroutineScope) {
    val tiles: StateFlow<List<AppTile>> = combine(graph.settings.settings, graph.apps.sessions.running) { s, running -> tiles(s, running) }
        .stateIn(scope, SharingStarted.Eagerly, tiles(graph.settings.settings.value, emptySet()))

    companion object {
        /** The route, the feature switch it obeys, the session it may run, and one line on what it does. */
        private data class Entry(val route: Route, val feature: Feature, val session: SessionApp?, val blurb: String)

        private val ENTRIES = listOf(
            Entry(Route.EvenAi, Feature.EvenAi, null, "Ask by voice; answers on the glasses"),
            Entry(Route.Conversate, Feature.Conversate, SessionApp.Conversate, "Captions and cues while you talk"),
            Entry(Route.Translate, Feature.Translate, SessionApp.Translate, "What is said, in your language"),
            Entry(Route.Transcribe, Feature.Transcribe, SessionApp.Transcribe, "Live captions, saved as text"),
            Entry(Route.Teleprompt, Feature.Teleprompt, SessionApp.Teleprompt, "Your scripts, scrolled as you speak"),
            Entry(Route.Navigate, Feature.Navigate, SessionApp.Navigate, "Turn-by-turn on the glasses"),
            Entry(Route.QuickList, Feature.QuickList, null, "Tasks, ticked off on the glasses"),
            Entry(Route.Notes, Feature.Notes, null, "Voice notes and your note folder"),
            Entry(Route.Terminal, Feature.Terminal, null, "Your coding agent's sessions"),
            Entry(Route.Dashboard, Feature.Dashboard, null, "Calendar, weather, news, stocks"),
            Entry(Route.Notifications, Feature.Notifications, null, "Which apps reach the glasses"),
        )

        val ROUTES: List<Route> = ENTRIES.map { it.route }

        fun tiles(s: AppSettings, running: Set<SessionApp>): List<AppTile> = ENTRIES.map { e ->
            AppTile(e.route, e.feature, e.blurb, s.feature(e.feature).enabled, e.session != null && e.session in running)
        }
    }
}
