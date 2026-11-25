package net.prototux.nothingeven.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.model.Cleartext
import net.prototux.nothingeven.ui.model.CleartextHost
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

/**
 * D52: every host the app may reach over plain HTTP, with why (listed here, or an `http://` URL the user entered),
 * and the list itself (`[network] cleartext_hosts`) to add to and remove from.
 */
@Composable
internal fun NetworkCard(ui: SettingsUi, model: SettingsModel) {
    SectionCard("Network") {
        SupportingText(Cleartext.EXPLANATION)
        val hosts = ui.cleartextHosts
        if (hosts.isEmpty()) SupportingText("No host is allowed over plain HTTP: every server is reached over HTTPS.")
        hosts.forEach { HostRow(it, model) }
        OutlinedTextField(
            value = ui.hostDraft,
            onValueChange = model::editHost,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Allow plain HTTP to a host") },
            placeholder = { Text("nas.lan or 192.168.1.20") },
            singleLine = true,
            isError = ui.hostProblem != null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            supportingText = { Text(ui.hostProblem ?: "The host only: no http://, port or path.") },
        )
        ThemedOutlinedButton(onClick = model::addCleartextHost, enabled = ui.hostDraft.isNotBlank()) { Text("Allow") }
    }
}

@Composable
private fun HostRow(h: CleartextHost, model: SettingsModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(h.host, style = MaterialTheme.typography.bodyLarge)
            SupportingText(why(h))
        }
        if (h.listed) TextButton(onClick = { model.removeCleartextHost(h.host) }) { Text("Remove") }
    }
}

private fun why(h: CleartextHost): String = when {
    h.listed && h.entered -> "Listed here, and in an http:// URL you entered"
    h.listed -> "Listed here"
    else -> "In an http:// URL you entered; change the URL to stop it"
}
