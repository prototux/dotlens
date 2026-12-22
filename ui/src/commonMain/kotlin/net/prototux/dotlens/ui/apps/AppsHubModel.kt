package net.prototux.dotlens.ui.apps

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.dotlens.core.device.Capabilities
import net.prototux.dotlens.core.device.DashboardPort
import net.prototux.dotlens.core.device.EvenAiPort
import net.prototux.dotlens.core.device.NotificationPort
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.TeleprompterPort
import net.prototux.dotlens.core.device.TranscribePort
import net.prototux.dotlens.core.device.TranslatePort
import net.prototux.dotlens.core.device.conversate.ConversatePort
import net.prototux.dotlens.core.device.navigate.NavigationPort
import net.prototux.dotlens.core.device.notes.NotePort
import net.prototux.dotlens.core.device.notes.QuickNotePort
import net.prototux.dotlens.core.device.quicklist.QuickListPort
import net.prototux.dotlens.core.device.terminal.TerminalPort
import net.prototux.dotlens.ui.graph.AppGraph
import net.prototux.dotlens.ui.graph.SessionApp
import net.prototux.dotlens.ui.model.AppSettings
import net.prototux.dotlens.ui.model.Feature
import net.prototux.dotlens.ui.shell.Route
import net.prototux.dotlens.core.device.TextPort

/** One glasses app in the hub: [enabled] is its Settings > Features switch, [running] a session on the glasses now. */
data class AppTile(val route: Route, val feature: Feature, val blurb: String, val enabled: Boolean, val running: Boolean, val supported: Boolean = true) {
    val status: String get() = when {
        !supported -> "Not available on these glasses"
        !enabled -> "Off in Settings"
        running -> "Running"
        else -> blurb
    }
}

/** Every glasses app with its own screen, in the order the hub shows them. */
class AppsHubModel(graph: AppGraph, scope: CoroutineScope) {
    val tiles: StateFlow<List<AppTile>> = combine(graph.settings.settings, graph.apps.sessions.running, graph.devices.capabilities, ::tiles)
        .stateIn(scope, SharingStarted.Eagerly, tiles(graph.settings.settings.value, emptySet(), null))

    companion object {
        /** The route, the feature switch it obeys, the ports of which the glasses need one for it, the session it may run, and one line on what it does. */
        private data class Entry(val route: Route, val feature: Feature, val port: Set<PortKey<*>>, val session: SessionApp?, val blurb: String)

        private val ENTRIES = listOf(
            Entry(Route.EvenAi, Feature.EvenAi, setOf(EvenAiPort), null, "Ask by voice; answers on the glasses"),
            Entry(Route.Conversate, Feature.Conversate, setOf(ConversatePort), SessionApp.Conversate, "Captions and cues while you talk"),
            Entry(Route.Brief, Feature.Brief, setOf(TextPort), SessionApp.Brief, "Experiment: a steady summary, help on a tap"),
            Entry(Route.Translate, Feature.Translate, setOf(TranslatePort), SessionApp.Translate, "What is said, in your language"),
            Entry(Route.Transcribe, Feature.Transcribe, setOf(TranscribePort), SessionApp.Transcribe, "Live captions, saved as text"),
            Entry(Route.Teleprompt, Feature.Teleprompt, setOf(TeleprompterPort), SessionApp.Teleprompt, "Your scripts, scrolled as you speak"),
            Entry(Route.Navigate, Feature.Navigate, setOf(NavigationPort), SessionApp.Navigate, "Turn-by-turn on the glasses"),
            Entry(Route.QuickList, Feature.QuickList, setOf(QuickListPort), null, "Tasks, ticked off on the glasses"),
            Entry(Route.Notes, Feature.Notes, setOf(NotePort, QuickNotePort), null, "Voice notes and your note folder"),
            Entry(Route.Terminal, Feature.Terminal, setOf(TerminalPort), null, "Your coding agent's sessions"),
            Entry(Route.Dashboard, Feature.Dashboard, setOf(DashboardPort), null, "Calendar, weather, news, stocks"),
            Entry(Route.Notifications, Feature.Notifications, setOf(NotificationPort), null, "Which apps reach the glasses"),
        )

        val ROUTES: List<Route> = ENTRIES.map { it.route }

        /** [caps] null: no glasses yet, so everything is offered. */
        fun tiles(s: AppSettings, running: Set<SessionApp>, caps: Capabilities?): List<AppTile> = ENTRIES.map { e ->
            AppTile(
                e.route, e.feature, e.blurb, s.feature(e.feature).enabled,
                running = e.session != null && e.session in running,
                supported = caps == null || e.port.any(caps::supports),
            )
        }
    }
}
