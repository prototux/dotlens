package net.prototux.nothingeven.ui.apps.terminal

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import net.prototux.nothingeven.ui.apps.FeatureOffNote
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.OutcomeLine
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.providers.ProviderCards

@Composable
fun TerminalSection(model: TerminalModel) {
    val ui by model.state.collectAsState()
    val p by model.providers.state.collectAsState()
    NoticeBar(ui.actions, model::dismissNotice)
    FeatureOffNote("Terminal", ui.enabled)
    LinkCard(model)
    NoticeBar(p.actions, model.providers::dismissNotice)
    ProviderCards(p, model.providers)
    SupportingText(
        "The token gives full control of the coding agent on that machine: treat it like an SSH key. even-terminal " +
            "serves plain HTTP; prefer a Tailscale address over the LAN.",
    )
    SectionCard("Sessions") {
        OutlinedButton(onClick = model::listSessions, enabled = !ui.actions.isRunning(TerminalModel.SESSIONS)) { Text("List sessions") }
        OutcomeLine(ui.sessions.result)
        ui.sessions.sessions.forEach { s ->
            Text(s.title.ifBlank { s.id }, style = MaterialTheme.typography.bodyLarge)
            SupportingText(listOfNotNull(s.provider, s.status).joinToString(" · "))
        }
    }
}

/** Masked like a password: the link carries the token. */
@Composable
private fun LinkCard(model: TerminalModel) {
    var link by remember { mutableStateOf("") }
    SectionCard("Pairing link") {
        SupportingText("Paste the URL even-terminal prints (http://host:port?token=…) to fill in the server and its token.")
        OutlinedTextField(
            link, { link = it }, Modifier.fillMaxWidth(), label = { Text("Link") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        TextButton(
            onClick = {
                model.usePairingLink(link)
                link = ""
            },
            enabled = link.isNotBlank(),
        ) { Text("Use link") }
    }
}
