package net.prototux.nothingeven.ui.apps

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import net.prototux.nothingeven.ui.common.OutcomeLine
import net.prototux.nothingeven.ui.common.SavedTextField
import net.prototux.nothingeven.ui.common.SecretSetting
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

@Composable
fun CalDavCard(title: String, ui: CalDavUi, editor: CalDavAccountEditor, collectionHint: String) {
    SectionCard(title) {
        SupportingText(collectionHint)
        SavedTextField("Collection URL", ui.account.url, editor::setUrl, placeholder = "https://dav.example/calendars/me/tasks/", url = true)
        SavedTextField("User name", ui.account.username, editor::setUsername)
        SecretSetting("Password", ui.passwordStored, editor::savePassword, editor::removePassword)
        ThemedOutlinedButton(onClick = editor::test, enabled = !ui.testing) { Text(if (ui.testing) "Testing…" else "Test connection") }
        OutcomeLine(ui.test)
    }
}
