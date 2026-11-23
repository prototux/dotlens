package net.prototux.nothingeven.ui.console

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.font.FontFamily
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.common.SwitchRow
import net.prototux.nothingeven.ui.common.EmptyState
import net.prototux.nothingeven.ui.common.InfoRow
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.wallClock
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.theme.LocalThemeSpec
import net.prototux.nothingeven.ui.theme.ThemedButton
import kotlin.time.Instant

@Composable
fun ConsoleScreen(model: ConsoleModel) {
    val ui by model.state.collectAsState()
    ScreenColumn("Console") {
        NoticeBar(ui.actions, model::dismissNotice)
        DebugBundleCard(ui, model)
        LinksCard(ui)
        if (ui.simulator) SimulatorCard(model)
        SectionCard("Input (${ui.input.size})") {
            SupportingText("What the glasses forward, as decoded. Shortcuts the glasses run themselves never show here.")
            if (ui.input.isEmpty()) EmptyState("Nothing received yet. Tap a touchpad while a phone-drawn page is up.")
            ui.input.forEach { Text("${clock(it.at)}  ${it.text}", style = mono()) }
        }
        SectionCard("Metrics") {
            if (ui.metrics.isEmpty()) EmptyState("No link metrics yet: they count bad heartbeats, recoveries and lost acks.")
            ui.metrics.forEach { (name, count) -> InfoRow(name, count.toString()) }
        }
        SectionCard("Unknown frames (${ui.unknownFrames.size})") {
            if (ui.unknownFrames.isEmpty()) EmptyState("None: every frame so far was decoded.")
            ui.unknownFrames.forEach { f ->
                Text("${clock(f.at)}  ch ${f.channel} cmd ${f.command}  fw ${f.firmware}  ${f.size} B", style = MaterialTheme.typography.bodySmall)
                Text(f.hex, style = mono())
            }
        }
        SectionCard("Log (${ui.log.size})") {
            TextButton(onClick = model::clear) { Text("Clear log, metrics, frames and input") }
            if (ui.log.isEmpty()) EmptyState("The driver has logged nothing yet.")
            ui.log.forEach { Text("${clock(it.at)}  ${it.text}", style = mono()) }
        }
    }
}

/** Shown under the switch: what the trace keeps and who sees it. */
internal const val FRAME_TRACE_NOTE =
    "Keeps the last 3000 messages to and from each lens, raw, for the debug bundle (frame-trace.jsonl). They hold " +
        "what the glasses show and send, such as notification text and transcripts. Off by default, kept in memory " +
        "only, off again after a restart; turning it off deletes what it held."

/** D43: one file for the hardware test kit; the Console's lists are its preview. */
@Composable
private fun DebugBundleCard(ui: ConsoleUi, model: ConsoleModel) {
    SectionCard("Debug bundle") {
        SupportingText("Link metrics, unknown frames, the logs and the app and firmware versions in one file, to attach to a hardware test report. No keys, passwords or tokens are in it.")
        if (ui.debugBundle) {
            val running = ui.actions.isRunning(ConsoleModel.EXPORT)
            ThemedButton(onClick = model::exportDebugBundle, enabled = !running) { Text(if (running) "Exporting…" else "Export debug bundle") }
        } else {
            SupportingText("This version cannot write a debug bundle yet.", MaterialTheme.colorScheme.error)
        }
        SwitchRow("Frame trace", ui.frameTrace, model::setFrameTrace)
        SupportingText(FRAME_TRACE_NOTE)
    }
}

@Composable
private fun LinksCard(ui: ConsoleUi) {
    SectionCard(if (ui.mode == BackendMode.Simulator) "Links (simulator)" else "Links") {
        ui.backendError?.let { SupportingText(it, MaterialTheme.colorScheme.error) }
        ui.links.forEach { (name, state) -> InfoRow(name, state?.name ?: "not running", linkColor(state)) }
    }
}

@Composable
private fun linkColor(state: LinkState?) = when (state) {
    LinkState.Ready, LinkState.Probing -> LocalThemeSpec.current.tokens.success
    LinkState.Error -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun mono() = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)

/** Local time with seconds: the Console is read next to the log files, which use the device's clock. */
private fun clock(at: Instant): String = wallClock(at).timeWithSeconds
