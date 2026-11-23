package net.prototux.nothingeven.ui.devices

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.graph.CompanionPhase
import net.prototux.nothingeven.ui.theme.LocalThemeSpec
import net.prototux.nothingeven.ui.theme.ThemedButton
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

/** D50: "Allow background connection", on the Devices screen and as a first-run step ([notices]: shows its own NoticeBar). */
@Composable
internal fun BackgroundCard(model: BackgroundModel, title: String? = "Background connection", notices: Boolean = true) {
    val ui by model.state.collectAsState()
    val v = ui.view
    SectionCard(title) {
        if (notices) NoticeBar(ui.actions, model::dismissNotice)
        SupportingText(BackgroundView.WHY)
        if (!v.loaded) {
            SupportingText("Reading what Android allows…")
            return@SectionCard
        }
        v.note?.let { SupportingText(it) }
        v.rows.forEach { row ->
            val color = when (row.phase) {
                CompanionPhase.Associated -> LocalThemeSpec.current.tokens.success
                CompanionPhase.Declined, CompanionPhase.NotFound, CompanionPhase.Failed -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurface
            }
            Text(row.text, style = MaterialTheme.typography.bodyLarge, color = color)
            val busy = ui.actions.isRunning(BackgroundModel.allowName(row.device))
            when (row.action) {
                RowAction.Allow -> ThemedButton(onClick = { model.allow(row.device) }, enabled = !busy) { Text("Allow background connection") }
                RowAction.Retry -> ThemedOutlinedButton(onClick = { model.allow(row.device) }, enabled = !busy) { Text("Ask again") }
                null -> Unit
            }
        }
        when (v.fallback) {
            Fallback.Offer -> {
                SupportingText(BackgroundView.FALLBACK)
                ThemedOutlinedButton(onClick = model::allowBattery, enabled = !ui.actions.isRunning(BackgroundModel.BATTERY)) {
                    Text("Allow unrestricted battery")
                }
            }
            Fallback.Done -> Text("Unrestricted battery: allowed.", style = MaterialTheme.typography.bodyLarge, color = LocalThemeSpec.current.tokens.success)
            Fallback.Hidden -> Unit
        }
        ThemedOutlinedButton(onClick = model::refresh) { Text("Check again") }
    }
}
