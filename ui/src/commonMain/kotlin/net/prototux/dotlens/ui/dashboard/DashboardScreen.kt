package net.prototux.nothingeven.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.ChoiceButton
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.SwitchRow
import net.prototux.nothingeven.ui.model.DashboardSettings
import net.prototux.nothingeven.ui.shell.LocalNavigator
import net.prototux.nothingeven.ui.shell.Route
import net.prototux.nothingeven.ui.theme.ThemedButton
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

@Composable
fun DashboardScreen(model: DashboardModel) {
    val ui by model.state.collectAsState()
    ScreenColumn("Dashboard") {
        NoticeBar(ui.actions, model::dismissNotice)
        SectionCard("Widgets") {
            SupportingText("Shown on the glasses in this order. Set up each provider's server on the Providers screen.")
            ui.widgets.forEachIndexed { i, w -> WidgetRow(w, first = i == 0, last = i == ui.widgets.lastIndex, model) }
            LocalNavigator.current?.let { nav -> ThemedOutlinedButton(onClick = { nav.open(Route.Providers) }) { Text("Set up providers") } }
        }
        WeatherCard(ui.weather, model)
        StocksCard(ui, model)
        SectionCard("Refresh") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Every", style = MaterialTheme.typography.bodyLarge)
                ChoiceButton("${ui.refreshMinutes} min", DashboardSettings.REFRESH_CHOICES, { "$it min" }, model::setRefreshMinutes)
            }
            ThemedButton(onClick = { model.refreshNow() }, enabled = !ui.actions.isRunning(DashboardModel.REFRESH)) { Text("Refresh now") }
        }
    }
}

/** Two lines, so the name keeps its width on a phone: the switch and name, then the provider and the order. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WidgetRow(w: WidgetUi, first: Boolean, last: Boolean, model: DashboardModel) {
    Column {
        SwitchRow(w.kind.label, w.settings.enabled, { model.setEnabled(w.kind, it) })
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ChoiceButton(w.provider?.label ?: "Pick a provider", w.choices, { it.label }, { model.setProvider(w.kind, it.id) }, enabled = w.settings.enabled)
            MoveButton("Up", "Move ${w.kind.label} up", enabled = !first) { model.move(w.kind, -1) }
            MoveButton("Down", "Move ${w.kind.label} down", enabled = !last) { model.move(w.kind, 1) }
        }
    }
}

@Composable
private fun MoveButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.semantics { contentDescription = description }) { Text(label) }
}
