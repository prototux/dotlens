package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.data.firmware.FirmwareImportException
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.RingDriver
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FirmwareInspector
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.OtaPort
import net.prototux.nothingeven.core.device.firmware.PackageFormat
import net.prototux.nothingeven.core.device.firmware.PackageInfo
import net.prototux.nothingeven.core.device.firmware.RealFlash
import net.prototux.nothingeven.core.device.firmware.RealFlashDecision
import net.prototux.nothingeven.core.device.firmware.RingDfuEngine
import net.prototux.nothingeven.core.features.firmware.CheckId
import net.prototux.nothingeven.core.features.firmware.FailureWords
import net.prototux.nothingeven.core.features.firmware.FirmwareDeps
import net.prototux.nothingeven.core.features.firmware.FirmwareFeature
import net.prototux.nothingeven.core.features.firmware.FirmwareState
import net.prototux.nothingeven.core.features.firmware.FlashActivity
import net.prototux.nothingeven.core.features.firmware.FlashStage
import net.prototux.nothingeven.core.features.firmware.LinkQuality
import net.prototux.nothingeven.core.features.firmware.LinkQualityMonitor
import net.prototux.nothingeven.core.features.firmware.SafetyChecks
import net.prototux.nothingeven.core.features.firmware.Verdict
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.providers.firmware.DownloadedFirmware
import net.prototux.nothingeven.ui.graph.CheckState
import net.prototux.nothingeven.ui.graph.DownloadEvent
import net.prototux.nothingeven.ui.graph.EvenRelease
import net.prototux.nothingeven.ui.graph.EvenServersApproval
import net.prototux.nothingeven.ui.graph.FirmwareBackend
import net.prototux.nothingeven.ui.graph.FirmwarePackage
import net.prototux.nothingeven.ui.graph.FirmwareTarget
import net.prototux.nothingeven.ui.graph.FlashEvent
import net.prototux.nothingeven.ui.graph.FlashStep
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.PackageSource
import net.prototux.nothingeven.ui.graph.RealFlashConsent
import net.prototux.nothingeven.ui.graph.SafetyCheck
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import net.prototux.nothingeven.core.features.firmware.SafetyCheck as CoreCheck

/**
 * Simulated glasses and ring for one rehearsal (`:core:sim` `SimFirmwareRig`, built by the app graph): the drivers
 * run on the simulator's radio only. [connect] starts them; [close] stops everything.
 */
class RehearsalRig(
    val glasses: GlassesDriver,
    val ring: RingDriver,
    val ringDfu: RingDfuEngine,
    val connect: suspend () -> Boolean,
    val close: () -> Unit,
)

/** Even's firmware servers, when the app has a client for them (`LiveEvenFirmware`). */
interface EvenFirmwareSource {
    /** Why a check cannot be made now (what the user has not added), in plain words; null when it can. Sends nothing. */
    suspend fun unavailable(): String?

    suspend fun check(target: FirmwareTarget, approval: EvenServersApproval): Loaded<List<EvenRelease>>

    /** Stores the release in the app's package store; the stored package's id is the screen's, its `unverified` a warning. */
    suspend fun download(release: EvenRelease, approval: EvenServersApproval): Loaded<DownloadedFirmware>
}

/**
 * The firmware screen's backend on both apps (PLAN §5 P7, D35). Packages live in [store] (imported files and
 * Even downloads alike), are inspected by [inspector] and checked against the live session's devices.
 *
 * Safety: [rehearse] runs the whole update through a [FirmwareFeature] on a fresh [RehearsalRig] (simulator only).
 * [flash] never reaches a driver in this version: real flashing is locked by `RealFlash.BUILD_ENABLED`,
 * `[firmware] real_flash_enabled` and the per-run phrase (the text the user typed compared with the one shown), and
 * the real-hardware path is not built until capture C16 and the user's OK, so it always answers with the refusal.
 *
 * While a rehearsal writes firmware, [flashing] is active, so the live session's other features pause exactly as
 * they will for a real update (D47).
 */
class LiveFirmware(
    private val store: FirmwarePackages,
    private val inspector: FirmwareInspector,
    private val session: StateFlow<GlassesSession?>,
    private val activeSessions: () -> List<String>,
    private val linkQuality: () -> LinkQuality,
    /** `[firmware] real_flash_enabled`. */
    private val realFlashFlag: () -> Boolean,
    /** The platform's file picker, then [FirmwarePackages.add] on [store]; null when the user cancelled. Null: no picker. */
    private val pickAndStore: (suspend () -> StoredPackage?)?,
    private val rig: (metrics: (LinkMetric) -> Unit) -> RehearsalRig,
    private val even: EvenFirmwareSource?,
    override val ringUpdates: Boolean,
    private val flashing: FlashActivity,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
) : FirmwareBackend {
    private val list = MutableStateFlow<List<FirmwarePackage>>(emptyList())
    override val packages: StateFlow<List<FirmwarePackage>> = list.asStateFlow()

    override val realFlashEnabled: Boolean get() = RealFlash.BUILD_ENABLED && realFlashFlag()

    override val importUnavailable: String? = if (pickAndStore == null) "Importing a file is not available on this device yet" else null

    /** Ids downloaded from Even in this run; everything else was imported. */
    private val downloaded = mutableSetOf<String>()

    /** Downloads of this run whose hash could not be compared with Even's: id to the plain reason (a warning). */
    private val unverified = mutableMapOf<String, String>()
    private val inspected = mutableMapOf<String, PackageInfo>()

    init {
        scope.launch { refresh() }
    }

    override suspend fun importPackage(target: FirmwareTarget): Loaded<FirmwarePackage> {
        val pick = pickAndStore ?: return Loaded.Failed(Outcome.Unsupported(importUnavailable.orEmpty()))
        val stored = try {
            pick() ?: return Loaded.Failed(Outcome.Failed("No file picked"))
        } catch (e: FirmwareImportException) {
            return Loaded.Failed(Outcome.Failed(e.message ?: "The file cannot be imported"))
        }
        refresh()
        val pkg = list.value.firstOrNull { it.id == stored.id } ?: return Loaded.Failed(Outcome.Failed("The file cannot be read back"))
        return if (pkg.target == target) Loaded.Ok(pkg)
        else Loaded.Failed(Outcome.Failed("${pkg.fileName} is a ${pkg.target.label.lowercase()} package, kept under ${pkg.target.label}"))
    }

    override suspend fun forget(id: String): Outcome = try {
        store.delete(id)
        inspected.remove(id)
        downloaded.remove(id)
        unverified.remove(id)
        refresh()
        Outcome.Ok()
    } catch (e: FirmwareImportException) {
        Outcome.Failed(e.message ?: "The package cannot be removed")
    }

    override suspend fun evenUnavailable(): String? = if (even == null) EVEN_UNAVAILABLE else even.unavailable()

    override suspend fun checkEven(target: FirmwareTarget, approval: EvenServersApproval): Loaded<List<EvenRelease>> =
        even?.check(target, approval) ?: Loaded.Failed(Outcome.Unsupported(EVEN_UNAVAILABLE))

    override fun download(release: EvenRelease, approval: EvenServersApproval): Flow<DownloadEvent> = flow {
        val source = even ?: return@flow emit(DownloadEvent.Failed(Outcome.Unsupported("Downloads are not available in this version")))
        emit(DownloadEvent.Progress(0, release.sizeBytes))
        when (val r = source.download(release, approval)) {
            is Loaded.Failed -> emit(DownloadEvent.Failed(r.outcome))
            is Loaded.Ok -> {
                val id = r.value.stored.id
                downloaded += id
                r.value.unverified?.let { unverified[id] = "Not checked against Even's hash ($it); only its size was" }
                refresh()
                val pkg = list.value.firstOrNull { it.id == id }
                emit(if (pkg != null) DownloadEvent.Done(pkg) else DownloadEvent.Failed(Outcome.Failed("The download cannot be read back")))
            }
        }
    }

    override fun checks(pkg: FirmwarePackage): Flow<List<SafetyCheck>> = flow {
        while (true) {
            emit(currentChecks(pkg))
            delay(CHECK_PERIOD)
        }
    }.distinctUntilChanged()

    override fun rehearse(pkg: FirmwarePackage): Flow<FlashEvent> = flow {
        emit(FlashEvent.Step(FlashStep.Preparing))
        val monitor = LinkQualityMonitor()
        val r = rig(monitor::record)
        try {
            if (!r.connect()) return@flow emit(FlashEvent.Failed(FlashStep.Preparing, "The simulator did not start"))
            val feature = FirmwareFeature(
                FirmwareDeps(
                    packages = store,
                    inspector = inspector,
                    glasses = { r.glasses },
                    ring = { r.ring },
                    ringDfu = { r.ringDfu },
                    linkQuality = monitor::assess,
                    log = log,
                ),
            )
            rehearseOn(feature, pkg)
        } finally {
            r.close()
        }
    }

    /**
     * Real hardware: refused in this version whatever [consent] says (see the class comment). The consent must be for
     * [pkg], and what the user typed must match the phrase shown; both are checked here again, not only on the screen.
     */
    override fun flash(pkg: FirmwarePackage, consent: RealFlashConsent): Flow<FlashEvent> = flow {
        val why = if (consent.packageId != pkg.id) {
            "the confirmation was typed for another package"
        } else {
            when (val d = RealFlash.authorize(realFlashFlag(), consent.phrase, consent.typed)) {
                is RealFlashDecision.Refused -> d.reasons.joinToString("; ")
                // Unreachable while BUILD_ENABLED is false; even then, no real-hardware path exists before C16.
                is RealFlashDecision.Granted -> "the real-hardware update is not built in this version"
            }
        }
        log("firmware: real flash of ${pkg.fileName} refused: $why")
        emit(FlashEvent.Failed(FlashStep.Preparing, "${RealFlash.NOTICE} ($why)"))
    }

    private suspend fun FlowCollector<FlashEvent>.rehearseOn(feature: FirmwareFeature, pkg: FirmwarePackage) {
        val device = if (pkg.target == FirmwareTarget.Ring) FirmwareDevice.Ring else FirmwareDevice.Glasses
        val runner = scope.launch { feature.run() }
        val pausing = scope.launch { flashing.follow(feature.flashing) }
        try {
            feature.prepare(pkg.id, device)
            val ready = withTimeoutOrNull(STEP_TIMEOUT) {
                feature.state.first { it !is FirmwareState.Idle && it !is FirmwareState.Checking }
            } ?: return emit(FlashEvent.Failed(FlashStep.Preparing, "The simulator's checks did not finish"))
            if (ready !is FirmwareState.AwaitingConfirmation) return emit(failure(ready, FlashStep.Preparing))
            feature.confirm()
            var last = FlashStep.Preparing
            feature.state.first { s ->
                val e = event(s, last)
                if (e != null) {
                    if (e is FlashEvent.Step) last = e.step
                    if (e is FlashEvent.Sending) last = FlashStep.SendingFile
                    emit(e)
                }
                s is FirmwareState.Done || s is FirmwareState.Failed || s is FirmwareState.Aborted
            }
        } finally {
            feature.abort()
            runner.cancel()
            pausing.cancel()
        }
    }

    private fun event(s: FirmwareState, last: FlashStep): FlashEvent? = when (s) {
        is FirmwareState.Flashing -> when (s.stage) {
            FlashStage.Starting -> FlashEvent.Step(FlashStep.Starting)
            FlashStage.Preparing -> FlashEvent.Step(FlashStep.SendingInfo)
            FlashStage.Transferring ->
                if (s.done != null && s.total != null) FlashEvent.Sending(s.done!!, s.total!!) else FlashEvent.Step(FlashStep.SendingFile)
            FlashStage.Verifying, FlashStage.Rebooting -> FlashEvent.Step(FlashStep.Checking)
        }
        is FirmwareState.Done -> FlashEvent.Step(FlashStep.Done)
        is FirmwareState.Failed, is FirmwareState.Aborted -> failure(s, last)
        else -> null
    }

    private fun failure(s: FirmwareState, step: FlashStep): FlashEvent.Failed = FlashEvent.Failed(
        step,
        when (s) {
            is FirmwareState.Blocked -> "The simulator's checks failed: " + s.checks.filter { it.blocking }.joinToString("; ") { it.detail }
            is FirmwareState.Unavailable -> s.reason
            is FirmwareState.RealFlashDisabled -> s.notice
            is FirmwareState.Failed -> s.reason.replaceFirstChar { it.uppercase() } +
                (s.resumeAt?.let { " (the simulator kept $it bytes; run again to continue)" }.orEmpty()) + recovery(s.ringInBootloader)
            is FirmwareState.Aborted -> "Stopped" + recovery(s.ringInBootloader)
            is FirmwareState.ImportFailed -> s.reason
            else -> "The simulator did not run the update"
        },
    )

    /** The checks for [pkg] against the live session's devices; real hardware unless the session runs on the simulator. */
    private fun currentChecks(pkg: FirmwarePackage): List<SafetyCheck> {
        val info = inspected[pkg.id] ?: return listOf(SafetyCheck("Package", CheckState.Failed, "The package is not inspected yet"))
        val s = session.value
        val checks: List<CoreCheck> = when (pkg.target) {
            FirmwareTarget.Glasses -> {
                val driver = s?.driver ?: return listOf(SafetyCheck(CONNECTED, CheckState.Failed, "No glasses are connected"))
                val target = driver.port(OtaPort)?.target ?: FlashTarget.Hardware
                SafetyChecks.glasses(driver.status.value, info, target, force = false, activeSessions(), linkQuality())
            }
            FirmwareTarget.Ring -> {
                val ring = s?.ring ?: return listOf(SafetyCheck(CONNECTED, CheckState.Failed, "No ring is paired"))
                SafetyChecks.ring(ring.status.value, info, activeSessions())
            }
        }
        return checks.map { SafetyCheck(label(it.id), state(it.verdict), it.detail) }
    }

    private suspend fun refresh() {
        val stored = try {
            store.list()
        } catch (e: FirmwareImportException) {
            log("firmware: packages unreadable: ${e.message}")
            return
        }
        list.value = stored.mapNotNull { p ->
            val info = inspected[p.id] ?: try {
                store.read(p.id)?.let(inspector::inspect)?.also { inspected[p.id] = it }
            } catch (e: FirmwareImportException) {
                log("firmware: ${p.name}: ${e.message}")
                null
            }
            info?.let { toUi(p, it) }
        }
    }

    private fun toUi(p: StoredPackage, info: PackageInfo) = FirmwarePackage(
        id = p.id,
        target = if (info.device == FirmwareDevice.Ring) FirmwareTarget.Ring else FirmwareTarget.Glasses,
        fileName = p.name,
        version = info.version,
        sizeBytes = p.size,
        sha256 = info.sha256,
        source = if (p.id in downloaded) PackageSource.Downloaded else PackageSource.Imported,
        problems = problems(info),
        warnings = listOfNotNull(unverified[p.id]),
    )

    private fun problems(info: PackageInfo): List<String> = buildList {
        if (info.device == null || info.format == PackageFormat.Unknown) add("Not a firmware package this app recognises")
    }

    private companion object {
        val CHECK_PERIOD: Duration = 2.seconds
        val STEP_TIMEOUT: Duration = 60.seconds
        const val CONNECTED = "Connected"
        const val EVEN_UNAVAILABLE = "Checking Even's servers is not available in this version"

        /**
         * A ring left in its update mode: what that means on a real ring and how to get out of it. The next simulator
         * run starts from a fresh simulated ring, so it says so.
         */
        fun recovery(ringInBootloader: Boolean): String =
            if (!ringInBootloader) "" else ". " + FailureWords.RING_RECOVERY + " (The next simulator run starts with a fresh simulated ring.)"

        fun label(id: CheckId): String = when (id) {
            CheckId.Connected -> CONNECTED
            CheckId.Package -> "Package"
            CheckId.Battery -> "Battery"
            CheckId.SameFirmware -> "Same firmware on both lenses"
            CheckId.Version -> "Version"
            CheckId.LinkQuality -> "Connection quality"
            CheckId.OtherFeatures -> "No other app running"
            CheckId.InCase -> "Glasses in their case"
        }

        /** Only a passed (or forced) check is [CheckState.Passed]; what the device does not report stays unknown. */
        fun state(v: Verdict): CheckState = when (v) {
            Verdict.Pass, Verdict.Overridden -> CheckState.Passed
            Verdict.Fail -> CheckState.Failed
            Verdict.Unknown, Verdict.NotReported -> CheckState.Unknown
        }
    }
}
