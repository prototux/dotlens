package net.prototux.nothingeven.ui.home

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.InfoRow
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.percent
import net.prototux.nothingeven.ui.common.yesNo
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.theme.LocalThemeSpec

@Composable
fun HomeScreen(model: HomeModel, onOpenDevices: () -> Unit) {
    val ui by model.state.collectAsState()
    ScreenColumn("Home") {
        NoticeBar(ui.actions, model::dismissNotice)
        if (ui.mode == BackendMode.Simulator) SupportingText("Simulator: no real glasses are used.")
        ui.backendError?.let { SupportingText(it, MaterialTheme.colorScheme.error) }
        GlassesCard(ui, onOpenDevices)
        RingCard(ui.ring, onOpenDevices)
        QuickActions(ui, model)
    }
}

@Composable
private fun GlassesCard(ui: HomeUi, onOpenDevices: () -> Unit) {
    SectionCard("Glasses") {
        Text(ui.glasses.label, style = MaterialTheme.typography.titleLarge, color = connectionColor(ui.glasses))
        if (ui.glasses == Connection.NotPaired) {
            SupportingText("Pair a G2 in Devices to start.")
            Button(onClick = onOpenDevices) { Text("Open Devices") }
            return@SectionCard
        }
        WearLine(ui)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ui.lenses.forEach { LensColumn(it, Modifier.weight(1f)) }
        }
        InfoRow("Charging", ui.charging.yesNo())
        InfoRow("In case", ui.inCase.yesNo())
        ui.caseBattery?.let { InfoRow("Case battery", it.percent()) }
    }
}

@Composable
private fun WearLine(ui: HomeUi) {
    val color = if (ui.wear == Wear.Worn) LocalThemeSpec.current.tokens.success else MaterialTheme.colorScheme.onSurfaceVariant
    Text(ui.wear.label, style = MaterialTheme.typography.titleMedium, color = color)
    if (ui.wearDetection == false) SupportingText("Wear detection is off in Glasses settings, so wear may not be reported.")
}

@Composable
private fun LensColumn(lens: LensUi, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${lens.lens.name} lens", style = MaterialTheme.typography.titleSmall)
        Text(lens.battery.percent(), style = figureStyle())
        Text(lens.connection.label, color = connectionColor(lens.connection), style = MaterialTheme.typography.bodyMedium)
        SupportingText("Firmware ${lens.firmware ?: "unknown"}")
        lens.link?.let { SupportingText("Link: ${it.name}") }
    }
}

@Composable
private fun RingCard(ring: RingUi?, onOpenDevices: () -> Unit) {
    SectionCard("Ring") {
        if (ring == null) {
            SupportingText("No R1 ring paired.")
            TextButton(onClick = onOpenDevices) { Text("Pair a ring in Devices") }
            return@SectionCard
        }
        Text(ring.connection.label, color = connectionColor(ring.connection), style = MaterialTheme.typography.titleMedium)
        Text(ring.battery.percent(), style = figureStyle())
        InfoRow("Charging", ring.charging.yesNo())
        InfoRow("Worn", ring.wearing.yesNo())
        ring.hand?.let { InfoRow("Hand", it.name) }
        InfoRow("Firmware", ring.firmware ?: "Unknown")
    }
}

@Composable
private fun QuickActions(ui: HomeUi, model: HomeModel) {
    SectionCard("Quick actions") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { model.sendTestNotification() }, enabled = ui.connected) { Text("Test notification") }
            OutlinedButton(onClick = { model.refreshDashboard() }, enabled = ui.connected) { Text("Refresh dashboard") }
            val silent = when (ui.silentMode) {
                true -> "Silent mode: on"
                false -> "Silent mode: off"
                null -> "Silent mode: unknown"
            }
            OutlinedButton(onClick = { model.toggleSilentMode() }, enabled = ui.connected && ui.silentMode != null) { Text(silent) }
        }
        if (!ui.connected) SupportingText("Actions need both lenses connected.")
    }
}

@Composable
private fun figureStyle(): TextStyle =
    MaterialTheme.typography.headlineMedium.copy(fontFamily = LocalThemeSpec.current.tokens.figureFont)

@Composable
internal fun connectionColor(c: Connection): Color = when (c) {
    Connection.Connected -> LocalThemeSpec.current.tokens.success
    Connection.Error -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
