package net.prototux.nothingeven.ui.firmware

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.LoadingRow
import net.prototux.nothingeven.ui.common.RadioOptions
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.graph.CheckState
import net.prototux.nothingeven.ui.graph.FirmwarePackage
import net.prototux.nothingeven.ui.graph.FirmwareTarget
import net.prototux.nothingeven.ui.graph.PackageSource
import net.prototux.nothingeven.ui.theme.LocalThemeSpec
import net.prototux.nothingeven.ui.theme.ThemedButton
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

/** One target's cards: where the package comes from, its checks, and the run. */
@Composable
internal fun TargetSection(t: TargetUi, ui: FirmwareUi, model: FirmwareModel) {
    PackagesCard(t, ui, model)
    t.selected?.let { ChecksCard(t) }
    RunCard(t, ui.realFlashEnabled, model)
}

@Composable
private fun PackagesCard(t: TargetUi, ui: FirmwareUi, model: FirmwareModel) {
    SectionCard("${t.target.label} packages") {
        if (t.packages.isEmpty()) SupportingText(FirmwareText.noPackage(ui.importUnavailable == null, ui.evenUnavailable == null))
        t.selected?.let { selected ->
            RadioOptions(t.packages, selected, ::packageTitle, ::packageDetail, { model.select(t.target, it.id) })
            ThemedOutlinedButton(onClick = { model.forget(selected.id) }, enabled = t.run?.running != true) { Text("Remove this package") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.importUnavailable == null) ThemedOutlinedButton(onClick = { model.importPackage(t.target) }) { Text("Import a file") }
            val canCheck = ui.evenUnavailable == null && t.even != EvenCheckUi.Checking
            ThemedOutlinedButton(onClick = { model.askEven(t.target) }, enabled = canCheck) { Text("Check Even servers") }
        }
        listOfNotNull(ui.importUnavailable, ui.evenUnavailable).forEach { SupportingText(it) }
        EvenResult(t, model)
        t.download?.let { d ->
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (d.failed == null) Progress(d.fraction)
                SupportingText(FirmwareText.download(d), if (d.failed != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (d.failed == null) TextButton(onClick = { model.cancel(t.target) }) { Text("Cancel download") }
        }
    }
}

@Composable
private fun EvenResult(t: TargetUi, model: FirmwareModel) {
    when (val e = t.even) {
        EvenCheckUi.NotAsked -> Unit
        EvenCheckUi.Checking -> LoadingRow("Asking Even's servers…")
        is EvenCheckUi.Failed -> SupportingText(FirmwareText.evenFailed(e.outcome), MaterialTheme.colorScheme.error)
        is EvenCheckUi.Listed -> {
            if (e.releases.isEmpty()) SupportingText("Even's servers offer no version for these devices.")
            e.releases.forEach { r ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.version + if (r.latest) " (latest)" else "", style = MaterialTheme.typography.bodyLarge)
                        val parts = listOfNotNull(r.sizeBytes?.let(FirmwareText::size), r.notes)
                        if (parts.isNotEmpty()) SupportingText(parts.joinToString(" · "))
                    }
                    TextButton(onClick = { model.download(r) }, enabled = !t.downloading) { Text("Download") }
                }
            }
        }
    }
}

private fun packageTitle(p: FirmwarePackage): String = (p.version ?: "Version not stated") + " · " + p.fileName

private fun packageDetail(p: FirmwarePackage): String {
    val from = if (p.source == PackageSource.Downloaded) "downloaded from Even" else "imported"
    val line = "${FirmwareText.size(p.sizeBytes)}, $from, fingerprint ${p.sha256.take(12)}" +
        if (p.warnings.isEmpty()) "" else ". Warning: ${p.warnings.joinToString("; ")}"
    return if (p.problems.isEmpty()) line else "$line. Cannot be used: ${p.problems.joinToString("; ")}"
}

@Composable
private fun ChecksCard(t: TargetUi) {
    SectionCard("Safety checks") {
        if (t.checks.isEmpty()) SupportingText("No checks reported yet.")
        val tokens = LocalThemeSpec.current.tokens
        t.checks.forEach { c ->
            val color = when (c.state) {
                CheckState.Passed -> tokens.success
                CheckState.Failed -> MaterialTheme.colorScheme.error
                CheckState.Unknown -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Column {
                Text(c.label, style = MaterialTheme.typography.bodyLarge)
                SupportingText(FirmwareText.check(c), color)
            }
        }
        SupportingText("The simulator run does not need the checks; a real update needs every one of them.")
    }
}

@Composable
private fun RunCard(t: TargetUi, realEnabled: Boolean, model: FirmwareModel) {
    SectionCard("Update on the simulator") {
        SupportingText("Runs every step of the ${t.target.label.lowercase()} update against the simulator. No real device is touched.")
        SupportingText(FirmwareText.PAUSES_OTHERS)
        t.run?.let { r ->
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (r.running) Progress(r.fraction)
                val color = if (r.failed != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                SupportingText((if (r.onSimulator) "Simulator: " else "Real device: ") + FirmwareText.run(r), color)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(onClick = { model.rehearse(t.target) }, enabled = t.canRehearse) { Text("Run on the simulator") }
            if (t.run?.running == true) TextButton(onClick = { model.cancel(t.target) }) { Text("Stop") }
        }
        if (t.rehearsed) SupportingText("This package went through the whole update on the simulator.", LocalThemeSpec.current.tokens.success)
        if (realEnabled) RealUpdate(t, model) else SupportingText("Updating the real ${realName(t.target)} is turned off in this version.")
    }
}

/** Only while real updates are on: the per-run phrase to type, then the button. */
@Composable
private fun RealUpdate(t: TargetUi, model: FirmwareModel) {
    val phrase = t.phrase
    if (phrase == null) {
        ThemedOutlinedButton(onClick = { model.prepareRealFlash(t.target) }) { Text("Update the real ${realName(t.target)}…") }
        return
    }
    SupportingText("To update the real ${realName(t.target)}, type: $phrase", MaterialTheme.colorScheme.error)
    OutlinedTextField(t.typed, { model.typeConfirmation(t.target, it) }, Modifier.fillMaxWidth(), label = { Text("Confirmation") }, singleLine = true)
    ThemedButton(onClick = { model.flashReal(t.target) }, enabled = t.typed.trim() == phrase) { Text("Update now") }
}

private fun realName(t: FirmwareTarget) = if (t == FirmwareTarget.Glasses) "glasses" else "ring"

@Composable
private fun Progress(fraction: Float?) {
    if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    else LinearProgressIndicator(Modifier.fillMaxWidth())
}
