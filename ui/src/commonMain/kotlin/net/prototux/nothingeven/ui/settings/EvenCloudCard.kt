package net.prototux.nothingeven.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.SwitchRow
import net.prototux.nothingeven.ui.model.Feature

/** The master switch (D8), the explanation the user sees before turning it on, and per-feature toggles. */
@Composable
internal fun EvenCloudCard(ui: SettingsUi, model: SettingsModel) {
    val s = ui.settings
    SectionCard("Even cloud") {
        SwitchRow(
            label = "Allow Even Realities' servers",
            checked = s.evenCloud,
            onChange = model::requestEvenCloud,
            supporting = if (s.evenCloud) "On: the features ticked below may reach Even's servers." else "Off: nothing in this app talks to Even's servers.",
        )
        SupportingText(EVEN_CLOUD_OFF_EXPLANATION)
        if (s.evenCloud) {
            HorizontalDivider()
            Text("Features that may use Even cloud", style = MaterialTheme.typography.titleSmall)
            Feature.entries.filter { it.evenCloudCapable }.forEach { f ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = s.feature(f).evenCloud, onCheckedChange = { model.setFeatureEvenCloud(f, it) })
                    Column(Modifier.weight(1f)) {
                        Text(f.label, style = MaterialTheme.typography.bodyLarge)
                        f.cloudUse?.let { SupportingText(it) }
                    }
                }
            }
        }
    }
    if (ui.confirmingEvenCloud) {
        AlertDialog(
            onDismissRequest = model::cancelEvenCloud,
            title = { Text("Allow Even cloud?") },
            text = { Text(ON_WARNING) },
            confirmButton = { TextButton(onClick = model::confirmEvenCloud) { Text("Allow") } },
            dismissButton = { TextButton(onClick = model::cancelEvenCloud) { Text("Keep off") } },
        )
    }
}

internal const val EVEN_CLOUD_OFF_EXPLANATION =
    "Your glasses work fully without Even's cloud: AI, transcription, translation, dashboard data and " +
        "updates come from the servers you set on the Providers screen. While this is off, every Even Realities " +
        "address is blocked inside the app, whatever a feature asks for."

private const val ON_WARNING =
    "Features you then tick may send audio, text, your location or device details to Even Realities' " +
        "servers, under Even's own terms and privacy policy. Each feature stays off until you tick it, and " +
        "you can turn this switch off again at any time."
