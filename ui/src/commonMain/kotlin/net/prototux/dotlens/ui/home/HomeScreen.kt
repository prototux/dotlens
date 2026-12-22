package net.prototux.dotlens.ui.home

import net.prototux.dotlens.core.device.GlassesModel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.prototux.dotlens.ui.common.Glyph
import net.prototux.dotlens.ui.common.GlyphIcon
import net.prototux.dotlens.ui.common.NoticeBar
import net.prototux.dotlens.ui.common.ScreenColumn
import net.prototux.dotlens.ui.common.SectionCard
import net.prototux.dotlens.ui.common.SupportingText
import net.prototux.dotlens.ui.evenai.AskCard
import net.prototux.dotlens.ui.evenai.EvenAiModel
import net.prototux.dotlens.ui.graph.BackendMode
import net.prototux.dotlens.ui.shell.Route
import net.prototux.dotlens.ui.theme.Figure
import net.prototux.dotlens.ui.theme.LocalThemeSpec
import net.prototux.dotlens.ui.theme.ThemedButton

/**
 * Home: the glasses and ring at a glance, what runs on the glasses now, quick starts, a question for Even AI and
 * the dashboard as the glasses show it.
 */
@Composable
fun HomeScreen(model: HomeModel, evenAi: EvenAiModel, onOpen: (Route) -> Unit) {
    val ui by model.state.collectAsState()
    val ask by evenAi.state.collectAsState()
    ScreenColumn("DotLens") {
        NoticeBar(ui.actions, model::dismissNotice)
        if (ui.mode == BackendMode.Simulator) SupportingText("Simulator: no real glasses are used.")
        ui.backendError?.let { SupportingText(it, MaterialTheme.colorScheme.error) }
        DevicesCard(ui, onOpen)
        OngoingCards(ui, model, onOpen)
        StartCard(ui, model, onOpen)
        AskCard(ask.ask, evenAi, title = "Ask Even AI")
        // The G1 has no dashboard this app can fill.
        if (ui.model == GlassesModel.G2) DashboardPreview(ui, onOpen)
        QuickActions(ui, model)
    }
}

@Composable
private fun DevicesCard(ui: HomeUi, onOpen: (Route) -> Unit) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlyphIcon(Glyph.Glasses, null, size = 32.dp)
            Column(Modifier.weight(1f)) {
                Text("Even ${ui.model.name}", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Text(ui.glasses.label, style = MaterialTheme.typography.bodyMedium, color = connectionColor(ui.glasses))
            }
            if (ui.glasses != Connection.NotPaired) {
                Figure(BatteryText.figure(ui.battery), MaterialTheme.typography.headlineMedium, contentDescription = BatteryText.spoken("Glasses", ui.battery))
            }
        }
        if (ui.glasses == Connection.NotPaired) {
            SupportingText("No glasses paired yet. Reset them, then pair them here.")
            ThemedButton(onClick = { onOpen(Route.GlassesHub) }) { Text("Pair glasses") }
        } else {
            GlassesLines(ui)
        }
        RingLine(ui.ring, onOpen)
    }
}

@Composable
private fun GlassesLines(ui: HomeUi) {
    val wearColor = if (ui.wear == Wear.Worn) LocalThemeSpec.current.tokens.success else MaterialTheme.colorScheme.onSurfaceVariant
    Text(ui.wear.label, style = MaterialTheme.typography.bodyLarge, color = wearColor)
    if (ui.wearDetection == false) SupportingText("Wear detection is off in Display and gestures, so wear may not be reported.")
    ui.lenses.forEach { SupportingText(BatteryText.lens(it)) }
    BatteryText.extras(ui.charging, ui.inCase, ui.caseBattery)?.let { SupportingText(it) }
}

@Composable
private fun RingLine(ring: RingUi?, onOpen: (Route) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GlyphIcon(Glyph.Ring, null, size = 24.dp)
        if (ring == null) {
            Text("No R1 ring paired", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { onOpen(Route.GlassesHub) }) { Text("Pair a ring") }
            return@Row
        }
        Column(Modifier.weight(1f)) {
            Text("R1 ring · ${ring.connection.label}", style = MaterialTheme.typography.bodyMedium, color = connectionColor(ring.connection))
            val worn = when (ring.wearing) {
                true -> "worn" + (ring.hand?.let { " on the ${it.name.lowercase()} hand" } ?: "")
                false -> "not worn"
                null -> "wear not reported"
            }
            val battery = if (ring.battery == null) " · battery not reported yet" else ""
            SupportingText(worn + (if (ring.charging == true) " · charging" else "") + battery)
        }
        Figure(BatteryText.figure(ring.battery), MaterialTheme.typography.titleLarge, contentDescription = BatteryText.spoken("Ring", ring.battery))
    }
}

@Composable
internal fun connectionColor(c: Connection): Color = when (c) {
    Connection.Connected -> LocalThemeSpec.current.tokens.success
    Connection.Error -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
