package net.prototux.nothingeven.ui.devices

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.ui.common.InfoRow
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SelectChip
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.percent
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.home.BatteryText
import net.prototux.nothingeven.ui.home.LinkSummary
import net.prototux.nothingeven.ui.shell.Route
import net.prototux.nothingeven.ui.shell.RouteLink
import net.prototux.nothingeven.ui.theme.LocalThemeSpec
import net.prototux.nothingeven.ui.theme.ThemedButton
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

/** The Glasses tab: pairing of the glasses and ring, the backend, and the way to their settings and health. */
@Composable
fun DevicesScreen(model: DevicesModel, onOpen: (Route) -> Unit, background: BackgroundModel? = null) {
    val ui by model.state.collectAsState()
    ScreenColumn("Glasses") {
        NoticeBar(ui.actions, model::dismissNotice)
        ui.backendError?.let { SupportingText(it, MaterialTheme.colorScheme.error) }
        SectionCard {
            RouteLink(Route.GlassesSettings, "Brightness, head-up, wear detection, shortcuts", onOpen)
            RouteLink(Route.Health, "Battery history and the R1 ring's health data", onOpen)
            RouteLink(Route.Firmware, "Installed versions, update packages and the update rehearsal", onOpen)
        }
        PairedCard(ui, model)
        RingCard(ui, model)
        // D50: shown once something is paired on the phone's Bluetooth (the simulator needs no association).
        if (background != null && ui.mode == BackendMode.Bluetooth && ui.pairing != null) BackgroundCard(background)
        ScanCard(ui.scan, model)
        if (ui.modes.size > 1) BackendCard(ui, model)
    }
}

@Composable
private fun BackendCard(ui: DevicesUi, model: DevicesModel) {
    SectionCard("Connect to") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.modes.sortedBy { it.ordinal }.forEach { mode ->
                SelectChip(modeLabel(mode), ui.mode == mode, { model.setMode(mode) })
            }
        }
        SupportingText("The simulator runs a virtual G2 and R1 inside the app; switching restarts the link.")
    }
}

private fun modeLabel(mode: BackendMode) = when (mode) {
    BackendMode.Bluetooth -> "Bluetooth"
    BackendMode.Simulator -> "Simulator"
}

@Composable
private fun PairedCard(ui: DevicesUi, model: DevicesModel) {
    SectionCard("Paired glasses") {
        val lenses = ui.pairing?.lenses.orEmpty()
        if (lenses.isEmpty()) {
            SupportingText("No glasses paired. Reset them so no other phone holds them, then scan below.")
        } else {
            Lens.entries.forEach { lens -> LensRows(lens, lenses[lens]?.toString(), ui.glasses) }
            TextButton(onClick = { model.forgetGlasses() }, enabled = ui.actions.running.isEmpty()) { Text("Forget glasses") }
        }
        SupportingText("Pairing is app-level: the addresses are remembered, no system Bluetooth bond is made.")
    }
}

@Composable
private fun RingCard(ui: DevicesUi, model: DevicesModel) {
    SectionCard("R1 ring") {
        val ring = ui.pairing?.ring
        if (DevicesModel.PAIR_RING in ui.actions.running) {
            SupportingText(RING_PROMPT)
            return@SectionCard
        }
        if (ring == null) {
            SupportingText("No ring paired. Scan, then pick \"Use as ring\". $RING_BOND_NOTE")
            return@SectionCard
        }
        val diagnosis = ui.ringDiagnosis
        val color = when (diagnosis) {
            RingDiagnosis.Connected -> LocalThemeSpec.current.tokens.success
            RingDiagnosis.Failed, RingDiagnosis.HeldElsewhere -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Text(diagnosis.summary, style = MaterialTheme.typography.titleMedium, color = color)
        diagnosis.advice?.let { SupportingText(it) }
        InfoRow("Address", ring.toString())
        InfoRow("Connection", LinkSummary.of(ui.ring?.link).label)
        val busy = ui.actions.running.isNotEmpty()
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedOutlinedButton(onClick = { model.startScan() }, enabled = !ui.scan.running) { Text("Check with a scan") }
            ThemedOutlinedButton(onClick = { model.registerRing() }, enabled = !busy) { Text("Register with glasses") }
            TextButton(onClick = { model.forgetRing() }, enabled = !busy) { Text("Forget ring") }
        }
        SupportingText("The glasses take ring gestures only from a ring they were told about; registering tells them again.")
    }
}

/** D49: the ring, unlike the glasses, is paired with Android; the system asks the user to confirm. */
internal const val RING_PROMPT =
    "Android now asks to pair with the ring: tap Pair in the system dialog (no code is needed). Keep this screen open until it is done."
internal const val RING_BOND_NOTE = "Android will ask to pair the ring with this phone; the glasses are never paired that way."

@Composable
private fun LensRows(lens: Lens, addr: String?, status: GlassesStatus) {
    Text(BatteryText.lensName(lens), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    InfoRow("Address", addr ?: "missing")
    InfoRow("Connection", LinkSummary.of(status.links[lens]).label)
    InfoRow("Battery", status.battery[lens].percent())
    InfoRow("Firmware", status.firmware[lens] ?: "Not reported yet")
}

/** Scan results; [glasses] and [rings] pick what is listed (the first-run flow pairs one at a time). */
@Composable
internal fun ScanCard(scan: ScanUi, model: DevicesModel, title: String = "Scan", glasses: Boolean = true, rings: Boolean = true) {
    SectionCard(title) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (scan.running) {
                ThemedOutlinedButton(onClick = { model.stopScan() }) { Text("Stop") }
            } else {
                ThemedButton(onClick = { model.startScan() }) { Text("Scan") }
            }
            SupportingText("Close the official Even app first: each lens and the ring serve one phone at a time.")
        }
        if (scan.running) LinearProgressIndicator(Modifier.fillMaxWidth())
        scan.error?.let { SupportingText(it, MaterialTheme.colorScheme.error) }
        val r = scan.results
        val shown = (if (glasses) r.glasses.size else 0) + (if (rings) r.rings.size else 0)
        if (!scan.running && shown == 0 && scan.error == null) {
            SupportingText(if (scan.finished) "Nothing found. Is it charged, awake and not connected to another phone?" else "Nothing found yet.")
        }
        if (glasses) r.glasses.forEach { GlassesRow(it, model) }
        if (rings) r.rings.forEach { RingRow(it, model) }
        if (r.other.isNotEmpty()) SupportingText("${r.other.size} other device(s) nearby.")
    }
}

@Composable
private fun GlassesRow(c: GlassesCandidate, model: DevicesModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Even G2 \u00b7 ${c.pairKey}", style = MaterialTheme.typography.bodyLarge)
            SupportingText("Left lens: ${c.left.describe()}")
            SupportingText("Right lens: ${c.right.describe()}")
        }
        ThemedButton(onClick = { model.pair(c) }, enabled = c.complete) { Text("Pair") }
    }
}

@Composable
private fun RingRow(a: Advert, model: DevicesModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(a.name ?: "Ring", style = MaterialTheme.typography.bodyLarge)
            SupportingText(a.describe())
        }
        ThemedButton(onClick = { model.pairRing(a) }) { Text("Use as ring") }
    }
}

private fun Advert?.describe(): String = if (this == null) "not found yet" else "$addr, ${signal(rssi)}"

/** Rough bands for the user; the dBm value is for the Console. */
private fun signal(rssi: Int): String = when {
    rssi >= -65 -> "strong signal"
    rssi >= -80 -> "fair signal"
    else -> "weak signal"
}
