package net.prototux.nothingeven.desktop.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.label
import net.prototux.nothingeven.ui.desktop.BundledLicence
import net.prototux.nothingeven.ui.desktop.bundledFontLicences

/** The Help menu's two dialogs. */
internal enum class InfoDialog { About, Licences }

@Composable
internal fun InfoDialogHost(dialog: InfoDialog, onClose: () -> Unit) = when (dialog) {
    InfoDialog.About -> AboutDialog(onClose)
    InfoDialog.Licences -> LicencesDialog(onClose)
}

@Composable
private fun AboutDialog(onClose: () -> Unit) = TextDialog("About ${LinkLine.APP}", onClose) {
    Text("${LinkLine.APP} ${AppInfo.version}", style = MaterialTheme.typography.titleMedium)
    Text(AppInfo.SUMMARY)
    Text("Licence: ${AppInfo.LICENCE}. ${AppInfo.WARRANTY}", style = MaterialTheme.typography.bodySmall)
    Text(AppInfo.NOT_AFFILIATED, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun LicencesDialog(onClose: () -> Unit) {
    val fonts by produceState<List<BundledLicence>?>(null) { value = bundledFontLicences() }
    TextDialog("Licences", onClose) {
        Text("${LinkLine.APP}: ${AppInfo.LICENCE}", style = MaterialTheme.typography.titleSmall)
        AppInfo.components.forEach { (name, licence) -> Text("$name: $licence", style = MaterialTheme.typography.bodyMedium) }
        fonts?.forEach { f ->
            Text("${f.name} (${f.licence})", style = MaterialTheme.typography.titleSmall)
            Text(
                f.text ?: "The licence text is missing from this build.",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }
}

/** A scrolling, selectable text dialog with one Close button. */
@Composable
private fun TextDialog(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text(title) },
        text = {
            SelectionContainer {
                Column(
                    Modifier.widthIn(max = 640.dp).heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { content() }
            }
        },
    )
}

/** The result of a menu or tray action (see [DesktopActions.notice]). */
@Composable
internal fun ActionNoticeDialog(actions: DesktopActions) {
    val notice by actions.notice.collectAsState()
    val n = notice ?: return
    TextDialog(n.action, actions::dismiss) { Text(n.outcome.label()) }
}
