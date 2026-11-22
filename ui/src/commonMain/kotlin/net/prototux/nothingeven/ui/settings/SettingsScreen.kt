package net.prototux.nothingeven.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.SwitchRow
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.DarkMode
import net.prototux.nothingeven.ui.model.ThemeId
import net.prototux.nothingeven.ui.shell.Route
import net.prototux.nothingeven.ui.shell.RouteLink
import net.prototux.nothingeven.ui.theme.supportsDynamicColor
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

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
        FeaturesCard(ui.settings, model)
        SectionCard("Configuration") {
            SupportingText(
                "Export writes the whole config.toml (these settings, Providers, Even AI and Dashboard); import " +
                    "replaces it. API keys stay in the secret store and are never exported.",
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
                FilterChip(selected = s.theme == t, onClick = { model.setTheme(t) }, label = { Text(t.label) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DarkMode.entries.forEach { m ->
                FilterChip(selected = s.darkMode == m, onClick = { model.setDarkMode(m) }, label = { Text(m.label) })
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
        s.features.keys.sortedBy { it.ordinal }.forEach { f ->
            SwitchRow(f.label, s.feature(f).enabled, { model.setFeatureEnabled(f, it) })
        }
    }
}
