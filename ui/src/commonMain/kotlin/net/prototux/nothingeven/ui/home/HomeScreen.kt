package net.prototux.nothingeven.ui.home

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
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.Glyph
import net.prototux.nothingeven.ui.common.GlyphIcon
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.percent
import net.prototux.nothingeven.ui.evenai.AskCard
import net.prototux.nothingeven.ui.evenai.EvenAiModel
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.shell.Route
import net.prototux.nothingeven.ui.theme.Figure
import net.prototux.nothingeven.ui.theme.LocalThemeSpec
import net.prototux.nothingeven.ui.theme.ThemedButton

/**
 * Home: the glasses and ring at a glance, what runs on the glasses now, quick starts, a question for Even AI and
 * the dashboard as the glasses show it.
 */
@Composable
fun HomeScreen(model: HomeModel, evenAi: EvenAiModel, onOpen: (Route) -> Unit) {
    val ui by model.state.collectAsState()
    val ask by evenAi.state.collectAsState()
    ScreenColumn("NothingEven") {
        NoticeBar(ui.actions, model::dismissNotice)
        if (ui.mode == BackendMode.Simulator) SupportingText("Simulator: no real glasses are used.")
        ui.backendError?.let { SupportingText(it, MaterialTheme.colorScheme.error) }
        DevicesCard(ui, onOpen)
        OngoingCards(ui, model, onOpen)
        StartCard(ui, model, onOpen)
        AskCard(ask.ask, evenAi, title = "Ask Even AI")
        DashboardPreview(ui, onOpen)
        QuickActions(ui, model)
    }
}

@Composable
private fun DevicesCard(ui: HomeUi, onOpen: (Route) -> Unit) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlyphIcon(Glyph.Glasses, null, size = 32.dp)
            Column(Modifier.weight(1f)) {
                Text("Even G2", style = MaterialTheme.typography.titleMedium)
                Text(ui.glasses.label, style = MaterialTheme.typography.bodyMedium, color = connectionColor(ui.glasses))
            }
            if (ui.glasses != Connection.NotPaired) Figure(ui.battery.percent(), MaterialTheme.typography.headlineMedium, contentDescription = "Glasses battery ${spoken(ui.battery)}")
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
    val parts = buildList {
        ui.lenses.forEach { add("${it.lens.name.first()} ${it.battery.percent()} ${it.connection.label.lowercase()}") }
        if (ui.charging == true) add("charging")
        if (ui.inCase == true) add("in the case" + (ui.caseBattery?.let { ", case ${it.percent()}" } ?: ""))
    }
    SupportingText(parts.joinToString(" · "))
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
            SupportingText(worn + if (ring.charging == true) " · charging" else "")
        }
        Figure(ring.battery.percent(), MaterialTheme.typography.titleLarge, contentDescription = "Ring battery ${spoken(ring.battery)}")
    }
}

/** "85 percent" rather than "85 %" for screen readers. */
internal fun spoken(level: Int?): String = level?.let { "$it percent" } ?: "unknown"

@Composable
internal fun connectionColor(c: Connection): Color = when (c) {
    Connection.Connected -> LocalThemeSpec.current.tokens.success
    Connection.Error -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
