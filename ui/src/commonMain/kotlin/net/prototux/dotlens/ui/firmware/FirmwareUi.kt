package net.prototux.nothingeven.ui.firmware

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.features.firmware.FirmwareVersion
import net.prototux.nothingeven.core.providers.firmware.EvenFirmwareAccountFactory
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.graph.CheckState
import net.prototux.nothingeven.ui.graph.EvenRelease
import net.prototux.nothingeven.ui.graph.FirmwarePackage
import net.prototux.nothingeven.ui.graph.FirmwareTarget
import net.prototux.nothingeven.ui.graph.FlashStep
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.SafetyCheck

/** The last answer of Even's servers for one target, after the user confirmed the D35 warning. */
sealed interface EvenCheckUi {
    data object NotAsked : EvenCheckUi
    data object Checking : EvenCheckUi
    data class Listed(val releases: List<EvenRelease>) : EvenCheckUi {
        val latest: EvenRelease? get() = releases.firstOrNull { it.latest }
    }
    data class Failed(val outcome: Outcome) : EvenCheckUi
}

data class DownloadUi(val version: String, val received: Long, val total: Long?, val failed: Outcome? = null) {
    val fraction: Float? get() = total?.takeIf { it > 0 }?.let { (received.toFloat() / it).coerceIn(0f, 1f) }
}

/** An update run, on the simulator or (once allowed) the real device. */
data class RunUi(
    val packageId: String,
    val onSimulator: Boolean,
    val step: FlashStep = FlashStep.Preparing,
    val sent: Long = 0,
    val total: Long = 0,
    /** Why it stopped, in plain words; null while running or after success. */
    val failed: String? = null,
) {
    val done: Boolean get() = step == FlashStep.Done && failed == null
    val running: Boolean get() = !done && failed == null
    val fraction: Float? get() = if (total > 0) (sent.toFloat() / total).coerceIn(0f, 1f) else null
}

/** One target's section of the screen (the glasses, or the ring on Android). */
data class TargetUi(
    val target: FirmwareTarget,
    val packages: List<FirmwarePackage> = emptyList(),
    val selected: FirmwarePackage? = null,
    val checks: List<SafetyCheck> = emptyList(),
    val even: EvenCheckUi = EvenCheckUi.NotAsked,
    val download: DownloadUi? = null,
    val run: RunUi? = null,
    /** The selected package went through the whole simulator run without a failure in this session. */
    val rehearsed: Boolean = false,
    /** What the user must type to update real hardware this time; null while real updates are off. */
    val phrase: String? = null,
    val typed: String = "",
) {
    /** A package to run: selected, inspected without problems, and no run or download going on. */
    val canRehearse: Boolean get() = selected != null && selected.problems.isEmpty() && run?.running != true && !downloading

    val downloading: Boolean get() = download != null && download.failed == null

    val checksPassed: Boolean get() = checks.isNotEmpty() && checks.all { it.state == CheckState.Passed }
}

data class FirmwareUi(
    val lenses: Map<Lens, String?> = Lens.entries.associateWith { null },
    val ringPaired: Boolean = false,
    val ringVersion: String? = null,
    val glasses: TargetUi = TargetUi(FirmwareTarget.Glasses),
    /** Null where ring updates do not exist (desktop, D22). */
    val ring: TargetUi? = null,
    /** The target whose D35 warning is open, naming [evenHosts]. */
    val confirmEvenFor: FirmwareTarget? = null,
    val evenHosts: List<String> = emptyList(),
    val realFlashEnabled: Boolean = false,
    /** Why "Import a file" cannot work here (Android has no picker yet); null shows the button. */
    val importUnavailable: String? = null,
    /** Why Even's servers cannot be checked (the Even account provider is not set up); null enables the button. */
    val evenUnavailable: String? = null,
    val actions: ActionStatus = ActionStatus(),
) {
    /**
     * The lenses report different releases (an interrupted update); the checks also say so before an update. Compared
     * like the safety check, by the first three parts: the fourth differs per lens on every capture (`FirmwareVersion`).
     */
    val lensesDiffer: Boolean get() = lenses.values.filterNotNull().map { FirmwareVersion.parse(it)?.release ?: it }.distinct().size > 1

    fun target(t: FirmwareTarget): TargetUi? = if (t == FirmwareTarget.Glasses) glasses else ring
}

/** Plain-language lines for the screen; pure so they are tested without Compose. */
object FirmwareText {
    /** Why real flashing is off, stated plainly on the screen (decision: no real G2 update frame before C16). */
    const val REAL_FLASH_OFF =
        "Updating real glasses or a real ring is turned off in this version. The update steps run on the simulator " +
            "only. Real updates stay off until an official Even update has been recorded and checked, so the app " +
            "sends exactly what Even's app sends, and until you agree to turn them on. A wrong update can leave the " +
            "glasses or the ring unusable."

    fun version(v: String?): String = v ?: "Not reported yet"

    fun size(bytes: Long): String = when {
        bytes >= 1_000_000 -> "${(bytes / 100_000) / 10.0} MB"
        bytes >= 1_000 -> "${bytes / 1_000} kB"
        else -> "$bytes B"
    }

    fun check(c: SafetyCheck): String = when (c.state) {
        CheckState.Passed -> "OK" + (c.detail?.let { ": $it" } ?: "")
        CheckState.Failed -> "Not met" + (c.detail?.let { ": $it" } ?: "")
        CheckState.Unknown -> "Cannot be checked yet" + (c.detail?.let { ": $it" } ?: "")
    }

    fun run(r: RunUi): String = when {
        r.failed != null -> "Stopped at “${r.step.label.lowercase()}”: ${r.failed}"
        r.done -> if (r.onSimulator) "The simulator accepted the update" else "Update finished"
        r.fraction != null -> "${r.step.label}: ${size(r.sent)} of ${size(r.total)}"
        else -> r.step.label + "…"
    }

    /** The empty packages card: only the ways that work here, and what makes Even's check work when it does not yet. */
    fun noPackage(canImport: Boolean, canCheckEven: Boolean): String = when {
        canImport && canCheckEven -> "No package yet. Import a file you have, or check Even's servers."
        canImport -> "No package yet. Import a file you have, or set up the Even account (firmware) in Providers to check Even's servers."
        canCheckEven -> "No package yet. Check Even's servers."
        else -> "No package yet. To get one here, set up the Even account (firmware) in Providers, then check Even's servers."
    }

    /** Under the Even check while the account is missing: how to get the token and key (`EvenFirmwareAccountFactory.HOW_TO`). */
    const val EVEN_HOW_TO: String = EvenFirmwareAccountFactory.HOW_TO

    /** Under the simulator run (D47). */
    const val PAUSES_OTHERS = "While the update runs, the other glasses apps pause; they start again when it ends."

    /** A failed check of Even's servers; the backend's text says whether anything was sent. */
    fun evenFailed(o: Outcome): String = o.detailText()

    fun download(d: DownloadUi): String = when {
        d.failed != null -> "Download of ${d.version} failed: ${d.failed.detailText()}"
        d.total != null -> "Downloading ${d.version}: ${size(d.received)} of ${size(d.total)}"
        else -> "Downloading ${d.version}: ${size(d.received)}"
    }

    private fun Outcome.detailText(): String = when (this) {
        is Outcome.Ok -> detail ?: "done"
        is Outcome.Unsupported -> detail
        is Outcome.Failed -> detail
    }
}
