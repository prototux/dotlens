package net.prototux.nothingeven.ui.notifications

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.SwitchRow
import net.prototux.nothingeven.ui.theme.ThemedButton
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

@Composable
fun NotificationsScreen(model: NotificationsModel) {
    val ui by model.state.collectAsState()
    ScreenColumn("Notifications") {
        NoticeBar(ui.actions, model::dismissNotice)
        SectionCard {
            SwitchRow("Show notifications on the glasses", ui.enabled, model::setEnabled)
            SwitchRow(
                "Forward all apps",
                ui.forwardAll,
                model::setForwardAll,
                enabled = ui.enabled,
                supporting = if (ui.forwardAll) "Every app's notifications go to the glasses; the list below is kept for later."
                else "Off: only the apps switched on below are forwarded.",
            )
            ThemedOutlinedButton(onClick = { model.sendNow() }) { Text("Send allow-list again") }
        }
        SectionCard("Allowed apps") {
            if (ui.apps.isEmpty()) SupportingText("No apps yet: nothing is forwarded until you switch one on (or Forward all apps).")
            ui.apps.forEach { AppRow(it, ui.enabled && !ui.forwardAll, model) }
        }
        AddAppCard(model)
    }
}

@Composable
private fun AppRow(app: NotificationApp, enabled: Boolean, model: NotificationsModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            SwitchRow(app.name, app.enabled, { model.setAllowed(app.appId, it) }, enabled = enabled, supporting = app.appId)
        }
        TextButton(onClick = { model.removeApp(app.appId) }) { Text("Remove") }
    }
}

/** Desktop has no installed-app list, so ids are entered by hand; Android shows its apps above. */
@Composable
private fun AddAppCard(model: NotificationsModel) {
    var id by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    SectionCard("Add an app by id") {
        OutlinedTextField(id, { id = it }, Modifier.fillMaxWidth(), label = { Text("App id (e.g. org.example.chat)") }, singleLine = true)
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name shown on the glasses") }, singleLine = true)
        ThemedButton(onClick = {
            if (model.addApp(id, name)) {
                id = ""
                name = ""
            }
        }) { Text("Add") }
    }
}
