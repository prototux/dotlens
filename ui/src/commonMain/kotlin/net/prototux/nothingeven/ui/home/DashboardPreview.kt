package net.prototux.nothingeven.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.WallClock
import net.prototux.nothingeven.ui.common.percent
import net.prototux.nothingeven.ui.common.wallClock
import net.prototux.nothingeven.ui.shell.Route
import net.prototux.nothingeven.ui.theme.Figure
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * The glasses' dashboard as a lens shows it: green on black whatever the theme, clock and date on the left, the
 * widgets in their order on the right. A layout preview: the widgets' live data stays on the glasses.
 */
@Composable
internal fun DashboardPreview(ui: HomeUi, onOpen: (Route) -> Unit) {
    val now by produceState(wallClock(Clock.System.now())) {
        while (true) {
            delay(CLOCK_TICK)
            value = wallClock(Clock.System.now())
        }
    }
    SectionCard("Dashboard") {
        Lens(now, ui)
        Row(verticalAlignment = Alignment.CenterVertically) {
            SupportingText(if (ui.widgets.isEmpty()) "No widget is on." else "Looking up shows this on the glasses.")
            TextButton(onClick = { onOpen(Route.Dashboard) }) { Text("Edit") }
        }
    }
}

@Composable
private fun Lens(now: WallClock, ui: HomeUi) {
    val spoken = "Dashboard preview: ${now.time}, ${now.date}, widgets ${ui.widgets.joinToString().ifEmpty { "none" }}"
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(Color.Black).padding(16.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(now.date, style = MaterialTheme.typography.labelMedium, color = LENS_GREEN)
            Figure(now.time, MaterialTheme.typography.headlineLarge, color = LENS_GREEN)
            if (ui.connected) Text(ui.battery.percent(), style = MaterialTheme.typography.labelMedium, color = LENS_GREEN)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ui.widgets.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = LENS_GREEN) }
            if (ui.widgets.isEmpty()) Text("—", style = MaterialTheme.typography.bodyMedium, color = LENS_GREEN)
        }
    }
}

/** The G2's micro-LED green, approximately; a preview colour, not a theme token. */
private val LENS_GREEN = Color(0xFF5BE37D)
private val CLOCK_TICK = 15.seconds
