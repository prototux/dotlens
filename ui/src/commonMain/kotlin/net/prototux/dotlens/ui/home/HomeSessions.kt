package net.prototux.dotlens.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.prototux.dotlens.ui.common.GlyphIcon
import net.prototux.dotlens.ui.common.SectionCard
import net.prototux.dotlens.ui.common.SupportingText
import net.prototux.dotlens.ui.graph.SessionApp
import net.prototux.dotlens.ui.shell.Route
import net.prototux.dotlens.ui.theme.LocalThemeSpec
import net.prototux.dotlens.ui.theme.ThemedOutlinedButton
import net.prototux.dotlens.core.device.GlassesModel

/** The app screen of each session app. */
internal val SessionApp.route: Route get() = when (this) {
    SessionApp.Conversate -> Route.Conversate
    SessionApp.Translate -> Route.Translate
    SessionApp.Transcribe -> Route.Transcribe
    SessionApp.Brief -> Route.Brief
    SessionApp.Teleprompt -> Route.Teleprompt
    SessionApp.Navigate -> Route.Navigate
}

/** One accent card per app running on the glasses (Even's "ongoing action" pattern), with Stop and Open. */
@Composable
internal fun OngoingCards(ui: HomeUi, model: HomeModel, onOpen: (Route) -> Unit) {
    val tokens = LocalThemeSpec.current.tokens
    SessionApp.entries.filter { it in ui.sessions.running }.forEach { app ->
        SectionCard(container = tokens.ongoing) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlyphIcon(app.route.glyph, null, color = tokens.onOngoing)
                Column(Modifier.weight(1f)) {
                    Text("${app.label} is running", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = tokens.onOngoing)
                    ui.sessions.detail(app)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = tokens.onOngoing) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val onAccent = ButtonDefaults.textButtonColors(contentColor = tokens.onOngoing)
                TextButton(onClick = { model.stop(app) }, enabled = !ui.actions.isRunning(HomeModel.stopName(app)), colors = onAccent) { Text("Stop") }
                TextButton(onClick = { onOpen(app.route) }, colors = onAccent) { Text("Open ${app.label}") }
            }
        }
    }
}

/**
 * Starts for the session apps not running. Conversate, Translate and Transcribe start on the glasses at once;
 * Teleprompt and Navigate open their screens, where the script or destination is picked.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StartCard(ui: HomeUi, model: HomeModel, onOpen: (Route) -> Unit) {
    // Everything but the brief is an app of the G2's firmware. An experiment that is off is not advertised here.
    val idle = SessionApp.entries.filter {
        it !in ui.sessions.running && if (it == SessionApp.Brief) it !in ui.sessions.off else ui.model == GlassesModel.G2
    }
    if (idle.isEmpty()) return
    SectionCard("Start on the glasses") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            idle.forEach { app ->
                val off = app in ui.sessions.off
                ThemedOutlinedButton(
                    onClick = { if (app.startsFromHome) model.start(app) else onOpen(app.route) },
                    enabled = !off && (!app.startsFromHome || (ui.connected && !ui.actions.isRunning(HomeModel.startName(app)))),
                ) {
                    GlyphIcon(app.route.glyph, null, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(app.label)
                }
            }
        }
        if (idle.any { !it.startsFromHome }) SupportingText("Teleprompt and Navigate open their screen first, to pick a script or a destination.")
        when {
            idle.any { it in ui.sessions.off } -> SupportingText("Greyed out: turned off in Settings > Features.")
            !ui.connected -> SupportingText("These need the glasses connected.")
        }
    }
}

/** One-tap glasses actions: test notification, dashboard refresh, silent mode. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuickActions(ui: HomeUi, model: HomeModel) {
    SectionCard("Quick actions") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedOutlinedButton(onClick = { model.sendTestNotification() }, enabled = ui.connected) { Text("Test notification") }
            ThemedOutlinedButton(onClick = { model.refreshDashboard() }, enabled = ui.connected) { Text("Refresh dashboard") }
            val silent = when (ui.silentMode) {
                true -> "Silent mode: on"
                false -> "Silent mode: off"
                null -> "Silent mode: unknown"
            }
            ThemedOutlinedButton(onClick = { model.toggleSilentMode() }, enabled = ui.connected && ui.silentMode != null) { Text(silent) }
        }
        if (!ui.connected) SupportingText("These need both lenses connected.")
    }
}
