package net.prototux.dotlens.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.dotlens.ui.common.NoticeBar
import net.prototux.dotlens.ui.common.ScreenColumn
import net.prototux.dotlens.ui.common.SectionCard
import net.prototux.dotlens.ui.common.SelectChip
import net.prototux.dotlens.ui.common.SupportingText
import net.prototux.dotlens.ui.common.SwitchRow
import net.prototux.dotlens.ui.model.AppSettings
import net.prototux.dotlens.ui.model.DarkMode
import net.prototux.dotlens.ui.model.Feature
import net.prototux.dotlens.ui.model.ThemeId
import net.prototux.dotlens.ui.shell.Route
import net.prototux.dotlens.ui.shell.RouteLink
import net.prototux.dotlens.ui.theme.ThemedOutlinedButton
import net.prototux.dotlens.ui.theme.supportsDynamicColor

/** The Settings tab: the look, Even cloud, features, the config file, and the way to Providers and the Console. */
@Composable
fun SettingsScreen(model: SettingsModel, onOpen: (Route) -> Unit, onRunSetup: () -> Unit) {
    val ui by model.state.collectAsState()
    ScreenColumn("Settings") {
        NoticeBar(ui.actions, model::dismissNotice)
        SectionCard {
            RouteLink(Route.Providers, "Servers, models and API keys for every feature", onOpen)
            RouteLink(Route.Console, "Link state, metrics, unknown frames, debug bundle", onOpen)
        }
        AppearanceCard(ui.settings, model)
        EvenCloudCard(ui, model)
        NetworkCard(ui, model)
        FeaturesCard(ui.settings, model)
        if (model.canTransferConfig) SectionCard("Configuration") {
            SupportingText(
                "Export saves these settings, Providers, Even AI and the dashboard to one file; Import replaces them " +
                    "from such a file. API keys stay in the secret store and are never exported.",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemedOutlinedButton(onClick = { model.exportConfig() }) { Text("Export") }
                ThemedOutlinedButton(onClick = { model.importConfig() }) { Text("Import") }
            }
        }
        SectionCard("Setup") {
            SupportingText("Walk through the first-run steps again: theme, permissions, pairing and providers.")
            ThemedOutlinedButton(onClick = onRunSetup) { Text("Run setup again") }
        }
    }
}

@Composable
private fun AppearanceCard(s: AppSettings, model: SettingsModel) {
    SectionCard("Appearance") {
        SupportingText("Theme changes only the look; the glasses stay connected.")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeId.entries.forEach { t ->
                SelectChip(t.label, s.theme == t, { model.setTheme(t) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DarkMode.entries.forEach { m ->
                SelectChip(m.label, s.darkMode == m, { model.setDarkMode(m) })
            }
        }
        if (supportsDynamicColor && s.theme == ThemeId.Material) {
            SwitchRow("Wallpaper colours", s.dynamicColor, model::setDynamicColor)
        }
    }
}

@Composable
private fun FeaturesCard(s: AppSettings, model: SettingsModel) {
    SectionCard("Features") {
        SupportingText("Turn off what you do not use; its glasses app then gets no data from this phone.")
        // Firmware updates have no glasses app to switch off: each check and download is asked for on its own screen.
        s.features.keys.filter { it != Feature.Firmware }.sortedBy { it.ordinal }.forEach { f ->
            SwitchRow(f.label, s.feature(f).enabled, { model.setFeatureEnabled(f, it) })
        }
    }
}
