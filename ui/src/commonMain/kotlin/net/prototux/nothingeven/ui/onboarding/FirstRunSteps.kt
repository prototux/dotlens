package net.prototux.nothingeven.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.Glyph
import net.prototux.nothingeven.ui.common.GlyphIcon
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SelectChip
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.devices.DevicesModel
import net.prototux.nothingeven.ui.devices.ScanCard
import net.prototux.nothingeven.ui.model.DarkMode
import net.prototux.nothingeven.ui.model.ThemeId
import net.prototux.nothingeven.ui.providers.ProviderReadiness
import net.prototux.nothingeven.ui.providers.summaries
import net.prototux.nothingeven.ui.settings.EVEN_CLOUD_OFF_EXPLANATION
import net.prototux.nothingeven.ui.theme.AppTheme
import net.prototux.nothingeven.ui.theme.LocalThemeSpec
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

private fun ThemeId.blurb(): String = when (this) {
    ThemeId.Nothing -> "Monochrome, one red accent, dot-matrix figures"
    ThemeId.Even -> "Light and calm, close to Even's own app"
    ThemeId.Material -> "Material You, coloured from your wallpaper where the system allows"
}

/** Each option drawn in its own theme, so the pick is seen, not described. */
@Composable
internal fun ThemeStep(ui: FirstRunUi, model: FirstRunModel) {
    SupportingText("Changes only how the app looks; you can switch any time in Settings.")
    listOf(ThemeId.Nothing, ThemeId.Even, ThemeId.Material).forEach { t ->
        ThemeOption(t, selected = ui.theme == t, darkMode = ui.darkMode) { model.setTheme(t) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DarkMode.entries.forEach { m -> SelectChip(m.label, ui.darkMode == m, { model.setDarkMode(m) }) }
    }
}

@Composable
private fun ThemeOption(theme: ThemeId, selected: Boolean, darkMode: DarkMode, onPick: () -> Unit) {
    val outline = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    AppTheme(theme, darkMode, dynamicColor = true) {
        val tokens = LocalThemeSpec.current.tokens
        Card(
            Modifier.fillMaxWidth().selectable(selected = selected, onClick = onPick, role = Role.RadioButton),
            border = BorderStroke(if (selected) 2.dp else 1.dp, outline),
        ) {
            Row(Modifier.padding(tokens.cardInset), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RadioButton(selected = selected, onClick = null)
                Column(Modifier.weight(1f)) {
                    Text(theme.label, style = MaterialTheme.typography.titleLarge)
                    Text(theme.blurb(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                GlyphIcon(Glyph.Glasses, null, size = 32.dp, color = MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

@Composable
internal fun PermissionsStep(ui: FirstRunUi, model: FirstRunModel) {
    SupportingText("What each permission is for. A feature whose permission is missing stays off until you allow it.")
    ui.permissions.forEach { p ->
        SectionCard(p.label) {
            SupportingText(p.why)
            when {
                p.granted -> Text("Allowed", style = MaterialTheme.typography.bodyLarge, color = LocalThemeSpec.current.tokens.success)
                p.blocked -> {
                    SupportingText("The system will not ask again. Allow it in the app's settings, then come back.")
                    ThemedOutlinedButton(onClick = { model.openSettings(p) }) { Text("Open settings") }
                }
                else -> ThemedOutlinedButton(onClick = { model.request(p) }, enabled = !ui.actions.isRunning(FirstRunModel.askName(p))) {
                    Text(if (p.required) "Allow (needed)" else "Allow")
                }
            }
        }
    }
    if (ui.missingRequired.isNotEmpty()) {
        SupportingText("Without ${ui.missingRequired.joinToString { it.label }} the glasses cannot connect.", MaterialTheme.colorScheme.error)
    }
    ThemedOutlinedButton(onClick = model::refreshPermissions) { Text("Check again") }
}

/** Pairing starts from a reset state: no other phone (or the official app) may hold the lenses. */
@Composable
internal fun GlassesStep(ui: FirstRunUi, devices: DevicesModel) {
    val d by devices.state.collectAsState()
    if (ui.glassesPaired) {
        PairedLine("Glasses paired. They connect by themselves from now on.")
        return
    }
    SectionCard("Before you scan") {
        Steps(
            "Close the official Even app (force-stop it): each lens talks to one phone at a time.",
            "Reset the glasses as Even's help describes, so no other phone holds them. This app pairs and signs in a reset pair by itself.",
            "Charge them a little and keep them near this device.",
        )
    }
    ScanCard(d.scan, devices, title = "Find your glasses", rings = false)
}

@Composable
internal fun RingStep(ui: FirstRunUi, devices: DevicesModel) {
    val d by devices.state.collectAsState()
    if (ui.ringPaired) {
        PairedLine("Ring paired. The glasses are told about it whenever they connect.")
        return
    }
    SupportingText("The R1 ring is optional: it adds gestures and health data.")
    SectionCard("Before you scan") {
        Steps(
            "Close the official Even app: the ring serves one phone at a time.",
            "Reset the ring if it was paired with another phone, and wake it by moving it.",
        )
    }
    ScanCard(d.scan, devices, title = "Find your ring", glasses = false)
}

@Composable
internal fun EvenCloudStep() {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlyphIcon(Glyph.Cloud, null, size = 32.dp)
            Text("Off", style = MaterialTheme.typography.headlineSmall)
        }
        SupportingText(EVEN_CLOUD_OFF_EXPLANATION)
        SupportingText("You can allow it later in Settings > Even cloud, one feature at a time, after a warning.")
    }
}

/** Speech to text and the LLM as they stand, and the way to set them up now. */
@Composable
internal fun ProvidersStep(model: FirstRunModel, onOpenProviders: () -> Unit) {
    val p by model.providers.state.collectAsState()
    SupportingText(
        "With Even cloud off, Even AI, Conversate, Translate and Transcribe use your own servers: an OpenAI-compatible " +
            "speech-to-text and language model (a local one works), or your lapin agent.",
    )
    SectionCard {
        summaries(p).forEach { s ->
            val ready = s.readiness == ProviderReadiness.Ready
            Text("${s.label}: ${if (ready) "set up" else s.detail ?: "not set up"}", style = MaterialTheme.typography.bodyLarge)
        }
        ThemedOutlinedButton(onClick = onOpenProviders) { Text("Set up providers now") }
        SupportingText("This ends the setup and opens Providers. You can also do it later from Settings.")
    }
}

@Composable
private fun PairedLine(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = LocalThemeSpec.current.tokens.success)
}

@Composable
private fun Steps(vararg lines: String) {
    lines.forEachIndexed { i, line -> SupportingText("${i + 1}. $line") }
}
