package net.prototux.nothingeven.ui.firmware

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.ui.common.InfoRow
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.graph.FirmwareTarget
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.providers.ProviderLinkCard

/** Firmware: installed versions, packages, Even's update check (D35), safety checks and the simulator run. */
@Composable
fun FirmwareScreen(model: FirmwareModel) {
    val ui by model.state.collectAsState()
    // The Even account is set up on Providers: read it again each time the screen is shown.
    LaunchedEffect(model) { model.refreshEven() }
    ScreenColumn("Firmware") {
        NoticeBar(ui.actions, model::dismissNotice)
        RealHardwareCard(ui.realFlashEnabled)
        InstalledCard(ui)
        // D46/D41: the token and signing key are entered on Providers only; this card says whether they are set.
        ProviderLinkCard(model.evenAccount, FirmwareText.EVEN_HOW_TO, title = "Even account")
        TargetSection(ui.glasses, ui, model)
        ui.ring?.let { TargetSection(it, ui, model) }
    }
    ui.confirmEvenFor?.let { EvenServersDialog(it, ui.evenHosts, model) }
}

/** The plain statement the safety rules ask for, first on the screen. */
@Composable
private fun RealHardwareCard(enabled: Boolean) {
    SectionCard("Real hardware", container = MaterialTheme.colorScheme.secondaryContainer) {
        if (enabled) {
            SupportingText(
                "Updating real hardware is turned on. Each update asks you to type a confirmation, " +
                    "and only after the same package ran on the simulator and every check passed.",
                MaterialTheme.colorScheme.onSecondaryContainer,
            )
        } else {
            Text(FirmwareText.REAL_FLASH_OFF, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

@Composable
private fun InstalledCard(ui: FirmwareUi) {
    SectionCard("Installed now") {
        Lens.entries.forEach { lens -> InfoRow(lensLabel(lens), FirmwareText.version(ui.lenses[lens])) }
        if (ui.lensesDiffer) SupportingText("The lenses run different versions. Update both to the same version.", MaterialTheme.colorScheme.error)
        InfoRow("R1 ring", if (ui.ringPaired) FirmwareText.version(ui.ringVersion) else "No ring paired")
        if (ui.ring == null) SupportingText("Ring updates run from the Android app.")
        SupportingText("Versions are read from the devices while they are connected.")
    }
}

private fun lensLabel(lens: Lens) = when (lens) {
    Lens.Left -> "Left lens"
    Lens.Right -> "Right lens"
}

/** D35: Even's servers are named, and nothing is sent before the user agrees. Updating needs its own OK later. */
@Composable
private fun EvenServersDialog(target: FirmwareTarget, hosts: List<String>, model: FirmwareModel) {
    AlertDialog(
        onDismissRequest = model::cancelEven,
        title = { Text("Contact Even's servers?", Modifier.semantics { heading() }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "To list the ${target.label.lowercase()} firmware versions, the app asks Even's servers. This " +
                        "is the one thing allowed with Even cloud off, and only after you agree. " +
                        "${Feature.Firmware.cloudUse}. Downloading a version you pick uses the same servers.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text("The app will contact:", style = MaterialTheme.typography.bodyMedium)
                hosts.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                Text(
                    "Nothing is installed by this. Updating asks you again, separately.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = model::confirmEven) { Text("Contact Even") } },
        dismissButton = { TextButton(onClick = model::cancelEven) { Text("Cancel") } },
    )
}
