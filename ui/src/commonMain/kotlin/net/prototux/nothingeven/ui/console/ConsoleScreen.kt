package net.prototux.nothingeven.ui.console

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.font.FontFamily
import net.prototux.nothingeven.ui.common.InfoRow
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText

@Composable
fun ConsoleScreen(model: ConsoleModel) {
    val ui by model.state.collectAsState()
    ScreenColumn("Console") {
        NoticeBar(ui.actions, model::dismissNotice)
        if (ui.simulator) SimulatorCard(model)
        SectionCard("Input (${ui.input.size})") {
            SupportingText("What the glasses forward, as decoded. Shortcuts the glasses run themselves never show here.")
            if (ui.input.isEmpty()) SupportingText("Nothing received yet.")
            ui.input.forEach { Text("${it.at}  ${it.text}", style = mono()) }
        }
        SectionCard("Links (${ui.mode.name})") {
            ui.links.forEach { (name, state) -> InfoRow(name, state?.name ?: "not running") }
        }
        SectionCard("Metrics") {
            if (ui.metrics.isEmpty()) SupportingText("No link metrics yet.")
            ui.metrics.forEach { (name, count) -> InfoRow(name, count.toString()) }
        }
        SectionCard("Unknown frames (${ui.unknownFrames.size})") {
            if (ui.unknownFrames.isEmpty()) SupportingText("None: every frame so far was decoded.")
            ui.unknownFrames.forEach { f ->
                Text("${f.at}  ch ${f.channel} cmd ${f.command}  fw ${f.firmware}  ${f.size} B", style = MaterialTheme.typography.bodySmall)
                Text(f.hex, style = mono())
            }
        }
        SectionCard("Log") {
            TextButton(onClick = model::clear) { Text("Clear log, metrics, frames and input") }
            ui.log.forEach { Text("${it.at}  ${it.text}", style = mono()) }
        }
    }
}

@Composable
private fun mono() = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
