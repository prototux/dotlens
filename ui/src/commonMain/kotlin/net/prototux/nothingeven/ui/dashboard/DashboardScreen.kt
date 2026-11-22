package net.prototux.nothingeven.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.ChoiceButton
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.model.DashboardSettings
import net.prototux.nothingeven.ui.shell.LocalNavigator
import net.prototux.nothingeven.ui.shell.Route

@Composable
fun DashboardScreen(model: DashboardModel) {
    val ui by model.state.collectAsState()
    ScreenColumn("Dashboard") {
        NoticeBar(ui.actions, model::dismissNotice)
        SectionCard("Widgets") {
            SupportingText("Shown on the glasses in this order. Set up each provider's server on the Providers screen.")
            ui.widgets.forEachIndexed { i, w -> WidgetRow(w, first = i == 0, last = i == ui.widgets.lastIndex, model) }
            LocalNavigator.current?.let { nav -> OutlinedButton(onClick = { nav.open(Route.Providers) }) { Text("Set up providers") } }
        }
        WeatherCard(ui.weather, model)
        StocksCard(ui, model)
        SectionCard("Refresh") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Every", style = MaterialTheme.typography.bodyLarge)
                ChoiceButton("${ui.refreshMinutes} min", DashboardSettings.REFRESH_CHOICES, { "$it min" }, model::setRefreshMinutes)
            }
            Button(onClick = { model.refreshNow() }, enabled = !ui.actions.isRunning(DashboardModel.REFRESH)) { Text("Refresh now") }
        }
    }
}

@Composable
private fun WidgetRow(w: WidgetUi, first: Boolean, last: Boolean, model: DashboardModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(checked = w.settings.enabled, onCheckedChange = { model.setEnabled(w.kind, it) })
        Text(w.kind.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        ChoiceButton(w.provider?.label ?: "Pick a provider", w.choices, { it.label }, { model.setProvider(w.kind, it.id) }, enabled = w.settings.enabled)
        TextButton(onClick = { model.move(w.kind, -1) }, enabled = !first) { Text("Up") }
        TextButton(onClick = { model.move(w.kind, 1) }, enabled = !last) { Text("Down") }
    }
}
