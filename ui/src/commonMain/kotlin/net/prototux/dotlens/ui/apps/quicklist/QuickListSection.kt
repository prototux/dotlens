package net.prototux.nothingeven.ui.apps.quicklist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.apps.FeatureOffNote
import net.prototux.nothingeven.ui.common.EmptyState
import net.prototux.nothingeven.ui.common.ErrorState
import net.prototux.nothingeven.ui.common.Glyph
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.RadioOptions
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.graph.TaskItem
import net.prototux.nothingeven.ui.model.QuickListBackendId
import net.prototux.nothingeven.ui.model.TaskProviderApp
import net.prototux.nothingeven.ui.providers.ProviderLinkCard
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

@Composable
fun QuickListSection(model: QuickListModel) {
    val ui by model.state.collectAsState()
    NoticeBar(ui.actions, model::dismissNotice)
    FeatureOffNote("QuickList", ui.enabled)
    ListCard(ui, model)
    SectionCard("Kept in") {
        RadioOptions(
            QuickListBackendId.entries, ui.settings.backend, { it.label }, { it.help }, model::setBackend,
            disabledWhy = { if (it in ui.available) null else "Not available on this device" },
        )
    }
    when (ui.settings.backend) {
        QuickListBackendId.CalDav -> ProviderLinkCard(model.caldav, "Tasks are kept in the tasks list of your CalDAV account (Nextcloud, Radicale...).")
        QuickListBackendId.AndroidTasks -> TaskAppCard(ui, model)
        QuickListBackendId.Local -> Unit
    }
}

@Composable
private fun ListCard(ui: QuickListUi, model: QuickListModel) {
    var text by remember { mutableStateOf("") }
    SectionCard("List") {
        ui.problem?.let { ErrorState(it, "Try again", model::refresh) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(text, { text = it }, Modifier.weight(1f), label = { Text("New item") }, singleLine = true)
            TextButton(
                onClick = {
                    model.add(text)
                    text = ""
                },
                enabled = text.isNotBlank(),
            ) { Text("Add") }
        }
        if (ui.items.isEmpty() && ui.problem == null) EmptyState("Nothing on the list. Add an item here or by voice on the glasses.", Glyph.QuickList)
        ui.items.forEach { ItemRow(it, model) }
        TextButton(onClick = model::refresh, enabled = !ui.actions.isRunning(QuickListModel.REFRESH)) { Text("Refresh") }
    }
}

@Composable
private fun ItemRow(item: TaskItem, model: QuickListModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = item.done, onCheckedChange = { model.setDone(item.id, it) })
        Text(
            item.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
            textDecoration = if (item.done) TextDecoration.LineThrough else null,
        )
        TextButton(onClick = { model.delete(item.id) }) { Text("Delete") }
    }
}

@Composable
private fun TaskAppCard(ui: QuickListUi, model: QuickListModel) {
    SectionCard("Task app") {
        SupportingText("Sync the app with your CalDAV server through DAVx5 (or the app's own sync).")
        RadioOptions(TaskProviderApp.entries, ui.settings.taskApp, { it.label }, { app ->
            val st = ui.taskApps.firstOrNull { it.app == app }
            when {
                st == null -> null
                !st.installed -> "Not installed"
                !st.permitted -> "Installed, access not granted yet"
                else -> "Installed, access granted"
            }
        }, model::setTaskApp)
        val picked = ui.taskApps.firstOrNull { it.app == ui.settings.taskApp }
        if (picked != null && picked.installed && !picked.permitted) {
            ThemedOutlinedButton(onClick = { model.requestAccess(picked.app) }) { Text("Allow access to ${picked.app.label}") }
        }
    }
}
