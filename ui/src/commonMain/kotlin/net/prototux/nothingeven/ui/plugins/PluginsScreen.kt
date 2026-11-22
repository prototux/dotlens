package net.prototux.nothingeven.ui.plugins

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.theme.ThemedButton
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

/** Plugins: our own glasses apps, drawn by this device on the glasses, with start, stop and their settings. */
@Composable
fun PluginsScreen(model: PluginsModel) {
    val ui by model.state.collectAsState()
    ScreenColumn("Plugins") {
        NoticeBar(ui.actions, model::dismissNotice)
        SectionCard {
            SupportingText(
                "Plugins are apps this device draws on the glasses. They are also in the glasses menu, after the " +
                    "built-in apps. One plugin runs at a time; starting another stops it.",
            )
        }
        if (ui.rows.isEmpty()) SectionCard { SupportingText("This build has no plugins.") }
        ui.rows.forEach { PluginCard(it, ui.actions.isRunning(PluginsModel.START), model) }
    }
    ui.settingsFor?.let { SettingsSheet(it, model::closeSettings) }
}

@Composable
private fun PluginCard(row: PluginRowUi, starting: Boolean, model: PluginsModel) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(PluginIcons.of(row.icon), contentDescription = null, modifier = Modifier.size(32.dp))
            Column(Modifier.weight(1f)) {
                Text(row.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                val color = if (row.problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                Text(row.status, style = MaterialTheme.typography.bodyMedium, color = color)
                row.frames?.let { SupportingText(it) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (row.running) {
                ThemedButton(onClick = model::stop) { Text("Stop") }
            } else {
                ThemedButton(onClick = { model.start(row.id) }, enabled = !starting) { Text("Start on the glasses") }
            }
            ThemedOutlinedButton(onClick = { model.openSettings(row.id) }) { Text("Settings") }
        }
    }
}

/** A placeholder until plugins have settings: per-plugin options will live here (D41 keeps servers in Providers). */
@Composable
private fun SettingsSheet(row: PluginRowUi, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${row.name} settings", Modifier.semantics { heading() }) },
        text = {
            Text(
                "This plugin has no settings yet. Servers and accounts it may use later are set up in Providers.",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
