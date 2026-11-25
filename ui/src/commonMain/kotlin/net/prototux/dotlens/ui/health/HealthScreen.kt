package net.prototux.nothingeven.ui.health

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.Sparkline
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.localTime
import net.prototux.nothingeven.ui.common.percent
import net.prototux.nothingeven.ui.home.Connection
import net.prototux.nothingeven.ui.theme.Figure
import kotlin.time.Clock

@Composable
fun HealthScreen(model: HealthModel) {
    val ui by model.state.collectAsState()
    ScreenColumn("Health") {
        SupportingText("Kept on this device only, for as long as the app runs. Nothing is sent to Even's cloud.")
        SectionCard("Battery") {
            if (ui.battery.isEmpty()) SupportingText("No battery readings yet.")
            ui.battery.forEach { b ->
                Headline(b.device.label, b.latest.percent())
                Sparkline(b.points)
                SupportingText("Last reading ${localTime(b.at, Clock.System.now())}; ${b.points.size} readings over the last day")
            }
        }
        SectionCard("R1 ring") {
            when {
                ui.ring == Connection.NotPaired -> SupportingText("No ring paired: health data comes from the R1 ring.")
                ui.metrics.isEmpty() -> SupportingText("No health records from the ring yet (ring: ${ui.ring.label}).")
            }
            ui.metrics.forEach { m ->
                Headline(m.label, m.value)
                Sparkline(m.points)
                SupportingText(m.detail)
            }
        }
        SectionCard("Sleep") { SupportingText(ui.sleep) }
    }
}

@Composable
private fun Headline(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Figure(value, MaterialTheme.typography.titleLarge, contentDescription = "$label $value")
    }
}
