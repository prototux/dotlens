package net.prototux.nothingeven.desktop.shell

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.MenuBar
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.DarkMode
import net.prototux.nothingeven.ui.model.ThemeId

/** File (config and debug bundle), View (theme) and Help. The theme items write the same setting as Settings. */
@Composable
internal fun FrameWindowScope.AppMenuBar(
    actions: DesktopActions,
    settings: AppSettings,
    onDialog: (InfoDialog) -> Unit,
    onQuit: () -> Unit,
) = MenuBar {
    Menu("File", mnemonic = 'F') {
        Item("Import config…", mnemonic = 'I', shortcut = KeyShortcut(Key.O, ctrl = true), onClick = actions::importConfig)
        Item("Export config…", mnemonic = 'E', shortcut = KeyShortcut(Key.S, ctrl = true), onClick = actions::exportConfig)
        Item("Export debug bundle…", mnemonic = 'D', onClick = actions::exportDebugBundle)
        Separator()
        Item("Quit", mnemonic = 'Q', shortcut = KeyShortcut(Key.Q, ctrl = true), onClick = onQuit)
    }
    Menu("View", mnemonic = 'V') {
        Menu("Theme", mnemonic = 'T') {
            ThemeId.entries.forEach { t ->
                RadioButtonItem(t.label, selected = settings.theme == t, onClick = { actions.setTheme(t) })
            }
        }
        Menu("Light or dark", mnemonic = 'L') {
            DarkMode.entries.forEach { m ->
                RadioButtonItem(m.label, selected = settings.darkMode == m, onClick = { actions.setDarkMode(m) })
            }
        }
    }
    Menu("Help", mnemonic = 'H') {
        Item("About ${LinkLine.APP}", mnemonic = 'A', onClick = { onDialog(InfoDialog.About) })
        Item("Licences", mnemonic = 'L', onClick = { onDialog(InfoDialog.Licences) })
    }
}
