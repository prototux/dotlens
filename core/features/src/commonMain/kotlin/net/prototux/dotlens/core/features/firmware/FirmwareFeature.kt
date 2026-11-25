package net.prototux.nothingeven.core.features.firmware

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.data.firmware.FirmwareImportException
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.device.FirmwareImage
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.RingDriver
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FirmwareInspector
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.OtaPort
import net.prototux.nothingeven.core.device.firmware.OtaProgress
import net.prototux.nothingeven.core.device.firmware.OtaRequest
import net.prototux.nothingeven.core.device.firmware.OtaStep
import net.prototux.nothingeven.core.device.firmware.PackageInfo
import net.prototux.nothingeven.core.device.firmware.RealFlash
import net.prototux.nothingeven.core.device.firmware.RealFlashAuthorization
import net.prototux.nothingeven.core.device.firmware.RealFlashDecision
import net.prototux.nothingeven.core.device.firmware.RingDfuEngine
import net.prototux.nothingeven.core.device.firmware.RingDfuProgress
import net.prototux.nothingeven.core.device.firmware.payload

/** Everything the firmware feature uses; the app graph builds it. */
class FirmwareDeps(
    val packages: FirmwarePackages,
    /** `:device:g2` `EvenPackageInspector`. */
    val inspector: FirmwareInspector,
    val glasses: () -> GlassesDriver? = { null },
    val ring: () -> RingDriver? = { null },
    /** Android: Nordic DFU; the sim: `RingDfuSim`; desktop: none (D22). */
    val ringDfu: () -> RingDfuEngine? = { null },
    /** `[firmware] real_flash_enabled`. */
    val realFlashEnabled: () -> Boolean = { false },
    /** Names of the features with a session running now (Conversate, Navigate, ...); empty when idle. */
    val activeSessions: () -> List<String> = { emptyList() },
    /** [LinkQualityMonitor.assess], fed from the glasses driver's metrics. */
    val linkQuality: () -> LinkQuality = { LinkQuality(Verdict.Unknown, "no link metrics are collected") },
    val log: (String) -> Unit = {},
)

/**
 * Firmware updates (PLAN §5 P7): import a package from a file, inspect it, run the [SafetyChecks], wait for the
 * user's explicit confirmation, then flash the glasses through [OtaPort] or the ring through [RingDfuEngine], with
 * abort and resume. The checks run again right before the first frame. On real hardware it stops at
 * [FirmwareState.RealFlashDisabled] in this version; the engines refuse as well, so nothing here can reach real
 * devices. Not a [net.prototux.nothingeven.core.features.Feature]: it runs on the user's request and must outlive
 * the link drop of the restart that ends an update. [run] serves the commands until cancelled.
 *
 * A ring update that stops after the ring restarted into its bootloader leaves the ring there (it does not run its
 * firmware, so its driver cannot connect): the feature remembers it until a ring update finishes, reports it in
 * [FirmwareState.Failed.ringInBootloader] / [FirmwareState.Aborted.ringInBootloader], and lets the next ring run
 * start without the ring's link and battery (`SafetyChecks.ring` with `inBootloader`). Only this instance knows:
 * after an app restart the ring simply reads as not connected.
 */
class FirmwareFeature(private val deps: FirmwareDeps) {
    private val stateFlow = MutableStateFlow<FirmwareState>(FirmwareState.Idle)
    val state: StateFlow<FirmwareState> = stateFlow.asStateFlow()

    private val packageFlow = MutableStateFlow<List<PackageEntry>>(emptyList())
    val packages: StateFlow<List<PackageEntry>> = packageFlow.asStateFlow()

    private val flashingFlow = MutableStateFlow(false)

    /** True while firmware is being written; other features should stay quiet meanwhile. */
    val flashing: StateFlow<Boolean> = flashingFlow.asStateFlow()

    private sealed interface Command {
        class Import(val name: String, val bytes: ByteArray) : Command
        data class Delete(val id: String) : Command
        data class Prepare(val id: String, val device: FirmwareDevice, val force: Boolean, val resumeFrom: Long) : Command
        data object Resume : Command
        data class Confirm(val typed: String?) : Command
        data object Abort : Command
        data object Dismiss : Command
    }

    /** Ready to flash once confirmed: the plan and the image read at prepare time. */
    private class Pending(val plan: FlashPlan, val image: FirmwareImage)

    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val inspected = mutableMapOf<String, PackageInfo>()
    private var pending: Pending? = null
    private var job: Job? = null

    /** A ring update stopped after the restart into the bootloader, and none has finished since. */
    private var ringInBootloader = false

    fun importPackage(name: String, bytes: ByteArray) = send(Command.Import(name, bytes))

    fun delete(id: String) = send(Command.Delete(id))

    /** Runs the checks for [id] on [device]; [force] allows a downgrade or an unknown version. */
    fun prepare(id: String, device: FirmwareDevice, force: Boolean = false, resumeFrom: Long = 0) =
        send(Command.Prepare(id, device, force, resumeFrom))

    /** After [FirmwareState.Failed] or [FirmwareState.Aborted] with an offset: checks and confirmation again. */
    fun resume() = send(Command.Resume)

    /** Starts the flash; on real hardware [typed] must be the shown phrase. */
    fun confirm(typed: String? = null) = send(Command.Confirm(typed))

    fun abort() = send(Command.Abort)

    fun dismiss() = send(Command.Dismiss)

    private fun send(c: Command): Boolean = commands.trySend(c).isSuccess

    suspend fun run(): Unit = coroutineScope {
        refresh()
        for (c in commands) handle(c, this)
    }

    private suspend fun handle(c: Command, scope: CoroutineScope) {
        val busy = job?.isActive == true
        if (busy && c !is Command.Abort && c !is Command.Import) return deps.log("firmware: $c ignored while flashing")
        when (c) {
            is Command.Import -> importPackage(c)
            is Command.Delete -> {
                deps.packages.delete(c.id)
                inspected.remove(c.id)
                refresh()
            }
            is Command.Prepare -> preparePlan(c.id, c.device, c.force, c.resumeFrom)
            Command.Resume -> resumePlan()
            is Command.Confirm -> confirm(c.typed, scope)
            Command.Abort -> job?.cancel()
            Command.Dismiss -> {
                pending = null
                stateFlow.value = FirmwareState.Idle
            }
        }
    }

    private suspend fun importPackage(c: Command.Import) {
        try {
            deps.packages.add(c.name, c.bytes)
            refresh()
            if (job?.isActive != true) stateFlow.value = FirmwareState.Idle
        } catch (e: FirmwareImportException) {
            stateFlow.value = FirmwareState.ImportFailed(e.message ?: "import failed")
        }
    }

    private suspend fun refresh() {
        packageFlow.value = deps.packages.list().mapNotNull { stored ->
            val info = inspected[stored.id] ?: try {
                deps.packages.read(stored.id)?.let(deps.inspector::inspect)?.also { inspected[stored.id] = it }
            } catch (e: FirmwareImportException) {
                deps.log("firmware: ${stored.name}: ${e.message}")
                null
            }
            info?.let { PackageEntry(stored, it) }
        }
    }

    private suspend fun preparePlan(id: String, device: FirmwareDevice, force: Boolean, resumeFrom: Long) {
        pending = null
        stateFlow.value = FirmwareState.Checking(id)
        val file = try {
            deps.packages.read(id)
        } catch (e: FirmwareImportException) {
            return unavailable(e.message ?: "the package cannot be read")
        } ?: return unavailable("no such package")
        val info = deps.inspector.inspect(file)
        val bytes = file.payload(info) ?: return unavailable("the package has no image to send")
        if (resumeFrom !in 0L..bytes.size.toLong()) return unavailable("cannot resume at $resumeFrom: the image has ${bytes.size} bytes")
        val target = target(device) ?: return
        val plan = FlashPlan(id, info, device, target, force, resumeFrom)
        val checks = checks(plan) ?: return
        val image = FirmwareImage(info.version ?: UNKNOWN_VERSION, bytes)
        stateFlow.value = when {
            target == FlashTarget.Hardware && !realFlashAllowed() -> FirmwareState.RealFlashDisabled(plan, checks, RealFlash.NOTICE)
            checks.any { it.blocking } -> FirmwareState.Blocked(plan, checks)
            else -> {
                pending = Pending(plan, image)
                val phrase = if (target == FlashTarget.Hardware) RealFlash.phrase(device, info.version) else null
                FirmwareState.AwaitingConfirmation(plan, checks, phrase)
            }
        }
    }

    private suspend fun resumePlan() {
        val (plan, at) = when (val s = stateFlow.value) {
            is FirmwareState.Failed -> s.plan to s.resumeAt
            is FirmwareState.Aborted -> s.plan to s.resumeAt
            else -> return deps.log("firmware: nothing to resume")
        }
        preparePlan(plan.packageId, plan.device, plan.force, at ?: 0L)
    }

    private fun confirm(typed: String?, scope: CoroutineScope) {
        val s = stateFlow.value as? FirmwareState.AwaitingConfirmation ?: return deps.log("firmware: nothing to confirm")
        val p = pending ?: return
        val authorization: RealFlashAuthorization? = if (s.plan.target == FlashTarget.Hardware) {
            when (val d = RealFlash.authorize(deps.realFlashEnabled(), s.phrase.orEmpty(), typed.orEmpty())) {
                is RealFlashDecision.Granted -> d.authorization
                is RealFlashDecision.Refused -> {
                    stateFlow.value = FirmwareState.RealFlashDisabled(s.plan, s.checks, "${RealFlash.NOTICE} (${d.reasons.joinToString("; ")})")
                    return
                }
            }
        } else {
            null
        }
        // The user may have read the screen for a while: battery, links and sessions are checked again.
        val checks = checks(s.plan) ?: return
        if (checks.any { it.blocking }) {
            stateFlow.value = FirmwareState.Blocked(s.plan, checks)
            return
        }
        pending = null
        job = scope.launch { flash(p, authorization) }
    }

    private suspend fun flash(p: Pending, authorization: RealFlashAuthorization?) {
        val plan = p.plan
        var resumeAt: Long? = plan.resumeFrom
        flashingFlow.value = true
        stateFlow.value = FirmwareState.Flashing(plan, FlashStage.Starting)
        try {
            when (plan.device) {
                FirmwareDevice.Glasses -> {
                    val port = deps.glasses()?.port(OtaPort) ?: return failed(plan, "the glasses disconnected", resumeAt)
                    port.install(OtaRequest(p.image, plan.info.headerDecoded, plan.resumeFrom), authorization).collect { progress ->
                        if (progress is OtaProgress.Transferring) resumeAt = progress.sent
                        stateFlow.value = glassesState(plan, progress)
                    }
                }
                FirmwareDevice.Ring -> {
                    val dfu = deps.ringDfu() ?: return failed(plan, "ring updates are not available here", null)
                    // Nordic's library restarts the transfer itself; there is no offset to resume from.
                    resumeAt = null
                    dfu.install(p.image, authorization).collect { progress ->
                        when (progress) {
                            RingDfuProgress.EnablingBootloader -> ringInBootloader = true
                            RingDfuProgress.Done -> ringInBootloader = false
                            else -> Unit
                        }
                        stateFlow.value = ringState(plan, progress)
                    }
                }
            }
        } catch (e: CancellationException) {
            stateFlow.value = FirmwareState.Aborted(plan, resumeAt, plan.device == FirmwareDevice.Ring && ringInBootloader)
            throw e
        } finally {
            flashingFlow.value = false
        }
        if (stateFlow.value is FirmwareState.Done) deps.log("firmware: ${plan.info.name} installed on the ${plan.device.name.lowercase()}")
    }

    private fun glassesState(plan: FlashPlan, p: OtaProgress): FirmwareState = when (p) {
        is OtaProgress.Step -> when (p.step) {
            OtaStep.Start -> FirmwareState.Flashing(plan, FlashStage.Starting)
            OtaStep.Information -> FirmwareState.Flashing(plan, FlashStage.Preparing)
            OtaStep.Transfer -> FirmwareState.Flashing(plan, FlashStage.Transferring)
            OtaStep.ResultCheck -> FirmwareState.Flashing(plan, FlashStage.Verifying)
            OtaStep.Rebooting -> FirmwareState.Flashing(plan, FlashStage.Rebooting)
        }
        is OtaProgress.Transferring -> FirmwareState.Flashing(plan, FlashStage.Transferring, p.sent, p.total)
        is OtaProgress.Done -> FirmwareState.Done(plan)
        is OtaProgress.Failed -> {
            deps.log("firmware: glasses update failed: ${p.failure}: ${p.detail}")
            FirmwareState.Failed(plan, FailureWords.glasses(p.failure, p.detail), p.resumeAt)
        }
    }

    private fun ringState(plan: FlashPlan, p: RingDfuProgress): FirmwareState = when (p) {
        RingDfuProgress.Starting -> FirmwareState.Flashing(plan, FlashStage.Starting)
        RingDfuProgress.EnablingBootloader -> FirmwareState.Flashing(plan, FlashStage.Preparing)
        is RingDfuProgress.Transferring ->
            FirmwareState.Flashing(plan, FlashStage.Transferring, ((p.part - 1) * 100L + p.percent), p.parts * 100L)
        RingDfuProgress.Validating -> FirmwareState.Flashing(plan, FlashStage.Verifying)
        RingDfuProgress.Done -> FirmwareState.Done(plan)
        is RingDfuProgress.Failed -> {
            deps.log("firmware: ring update failed: ${p.failure}${p.code?.let { " ($it)" }.orEmpty()}: ${p.detail}")
            FirmwareState.Failed(plan, FailureWords.ring(p.failure, p.detail), null, ringInBootloader)
        }
    }

    /** Null after setting [FirmwareState.Unavailable]. */
    private fun target(device: FirmwareDevice): FlashTarget? {
        val target = when (device) {
            FirmwareDevice.Glasses -> deps.glasses()?.port(OtaPort)?.target
            FirmwareDevice.Ring -> deps.ringDfu()?.target
        }
        if (target == null) {
            unavailable(
                if (device == FirmwareDevice.Glasses) "no glasses with an update service are connected"
                else "ring updates are not available here (Android only, D22)",
            )
        }
        return target
    }

    /** Null after setting [FirmwareState.Unavailable]. */
    private fun checks(plan: FlashPlan): List<SafetyCheck>? {
        val checks = when (plan.device) {
            FirmwareDevice.Glasses -> deps.glasses()?.let {
                SafetyChecks.glasses(it.status.value, plan.info, plan.target, plan.force, deps.activeSessions(), deps.linkQuality())
            }
            FirmwareDevice.Ring -> deps.ring()?.let { SafetyChecks.ring(it.status.value, plan.info, deps.activeSessions(), ringInBootloader) }
        }
        if (checks == null) unavailable(if (plan.device == FirmwareDevice.Glasses) "no glasses are connected" else "no ring is paired")
        return checks
    }

    private fun realFlashAllowed() = RealFlash.BUILD_ENABLED && deps.realFlashEnabled()

    private fun unavailable(reason: String) {
        stateFlow.value = FirmwareState.Unavailable(reason)
    }

    private fun failed(plan: FlashPlan, reason: String, resumeAt: Long?) {
        stateFlow.value = FirmwareState.Failed(plan, reason, resumeAt)
    }

    private companion object {
        const val UNKNOWN_VERSION = "unknown"
    }
}
