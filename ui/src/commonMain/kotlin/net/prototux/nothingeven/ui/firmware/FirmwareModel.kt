package net.prototux.nothingeven.ui.firmware

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.ui.apps.refused
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.DownloadEvent
import net.prototux.nothingeven.ui.graph.EvenRelease
import net.prototux.nothingeven.ui.graph.EvenServersApproval
import net.prototux.nothingeven.ui.graph.FirmwarePackage
import net.prototux.nothingeven.ui.graph.FirmwareTarget
import net.prototux.nothingeven.ui.graph.FlashEvent
import net.prototux.nothingeven.ui.graph.FlashStep
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.RealFlashConsent
import net.prototux.nothingeven.ui.graph.SafetyCheck
import net.prototux.nothingeven.ui.providers.ProviderKinds
import net.prototux.nothingeven.ui.providers.ProvidersModel
import kotlin.random.Random

/**
 * The Firmware screen: installed versions, packages (imported, or downloaded from Even's servers after the D35
 * warning), the safety checks, and the update run on the simulator.
 *
 * Real hardware has five gates here, all needed: the backend's `real_flash_enabled` flag (off in this version), a
 * package without warnings (one Even gave no usable hash for), a finished simulator run of the same package, every
 * safety check passed, and the per-run phrase typed exactly. The backend refuses on its own while the flag is off.
 *
 * Even's check is offered only when the backend says it can run ([FirmwareBackend.evenUnavailable]: the token and
 * signing key of the "Even account (firmware)" provider, D46). It is read at start and again by [refreshEven] each
 * time the screen is shown, since the user adds them on the Providers screen. [code] makes the phrase's number (a
 * test passes a fixed one).
 */
class FirmwareModel(
    graph: AppGraph,
    private val scope: CoroutineScope,
    private val code: () -> String = { Random.nextInt(1000, 10000).toString() },
) {
    private val backend = graph.firmware

    /** The "Even account (firmware)" provider the Even check signs with (D46), for the screen's provider card. */
    val evenAccount = ProvidersModel(graph, scope, listOf(ProviderKinds.EVEN_ACCOUNT))
    private val actions = ActionTracker(scope)
    private val local = MutableStateFlow(FirmwareTarget.entries.associateWith { Local() })
    private val dialog = MutableStateFlow<FirmwareTarget?>(null)
    private val evenBlocked = MutableStateFlow<String?>(null)
    private val jobs = mutableMapOf<FirmwareTarget, Job>()

    private val targets = if (backend.ringUpdates) FirmwareTarget.entries else listOf(FirmwareTarget.Glasses)

    /** What the model keeps per target; the packages and checks come from the backend. */
    private data class Local(
        val selected: String? = null,
        val even: EvenCheckUi = EvenCheckUi.NotAsked,
        val approval: EvenServersApproval? = null,
        val download: DownloadUi? = null,
        val run: RunUi? = null,
        val rehearsed: Set<String> = emptySet(),
        val phrase: String? = null,
        val typed: String = "",
    )

    private val sections: Flow<Map<FirmwareTarget, TargetUi>> =
        combine(backend.packages, local) { pkgs, l -> targets.associateWith { t -> section(t, pkgs, l.getValue(t)) } }

    private val checks: Flow<Map<FirmwareTarget, List<SafetyCheck>>> =
        combine(targets.map { t -> checksOf(t).map { t to it } }) { it.toMap() }

    private data class Extras(val dialog: FirmwareTarget?, val actions: ActionStatus, val evenUnavailable: String?)

    val state: StateFlow<FirmwareUi> = combine(
        graph.devices.glasses,
        graph.devices.ring,
        combine(sections, checks) { s, c -> s.mapValues { (t, ui) -> ui.copy(checks = c[t].orEmpty()) } },
        combine(dialog, actions.status, evenBlocked, ::Extras),
    ) { glasses, ring, s, x ->
        FirmwareUi(
            lenses = Lens.entries.associateWith { glasses.firmware[it] },
            ringPaired = ring != null,
            ringVersion = ring?.firmware,
            glasses = s.getValue(FirmwareTarget.Glasses),
            ring = s[FirmwareTarget.Ring],
            confirmEvenFor = x.dialog,
            evenHosts = backend.evenHosts,
            realFlashEnabled = backend.realFlashEnabled,
            importUnavailable = backend.importUnavailable,
            evenUnavailable = x.evenUnavailable,
            actions = x.actions,
        )
    }.stateIn(scope, SharingStarted.Eagerly, FirmwareUi(realFlashEnabled = backend.realFlashEnabled, importUnavailable = backend.importUnavailable))

    init {
        refreshEven()
    }

    /** Reads again whether Even's servers can be checked (the user may just have added the account in Providers). */
    fun refreshEven() {
        scope.launch { evenBlocked.value = backend.evenUnavailable() }
    }

    fun importPackage(target: FirmwareTarget) = actions.run(IMPORT) {
        when (val r = backend.importPackage(target)) {
            is Loaded.Ok -> {
                select(target, r.value.id)
                val problems = r.value.problems
                if (problems.isEmpty()) Outcome.Ok("Imported ${r.value.fileName}") else Outcome.Failed(problems.joinToString("; "))
            }
            is Loaded.Failed -> r.outcome
        }
    }

    fun select(target: FirmwareTarget, id: String) = edit(target) { it.copy(selected = id, phrase = null, typed = "") }

    fun forget(id: String) = actions.run(FORGET) { backend.forget(id) }

    /** Opens the D35 warning; nothing is sent until [confirmEven]. Refused while the check cannot run. */
    fun askEven(target: FirmwareTarget) {
        if (actions.refused(CHECK, evenBlocked.value)) return
        dialog.value = target
    }

    fun cancelEven() {
        dialog.value = null
    }

    /** The user confirmed the warning naming Even's servers: one check for that target. */
    fun confirmEven() {
        val target = dialog.value ?: return
        dialog.value = null
        val approval = EvenServersApproval(backend.evenHosts)
        edit(target) { it.copy(even = EvenCheckUi.Checking, approval = approval) }
        actions.run(CHECK) {
            when (val r = backend.checkEven(target, approval)) {
                is Loaded.Ok -> {
                    edit(target) { it.copy(even = EvenCheckUi.Listed(r.value)) }
                    Outcome.Ok(if (r.value.isEmpty()) "No versions offered" else "${r.value.size} versions offered")
                }
                is Loaded.Failed -> {
                    edit(target) { it.copy(even = EvenCheckUi.Failed(r.outcome), approval = null) }
                    r.outcome
                }
            }
        }
    }

    /** Only a version the confirmed check listed, under that check's approval. */
    fun download(release: EvenRelease) {
        val t = release.target
        val l = local.value.getValue(t)
        val listed = (l.even as? EvenCheckUi.Listed)?.releases.orEmpty()
        val approval = l.approval?.takeIf { release in listed }
        val why = when {
            approval == null -> "Check Even's servers first"
            jobs[t]?.isActive == true -> "Wait for the current download or run to finish"
            else -> null
        }
        if (actions.refused(DOWNLOAD, why) || approval == null) return
        edit(t) { it.copy(download = DownloadUi(release.version, 0, release.sizeBytes)) }
        jobs[t] = scope.launch { collectDownload(t, release, approval) }
    }

    fun cancel(target: FirmwareTarget) {
        jobs.remove(target)?.cancel()
        edit(target) { l ->
            l.copy(download = null, run = l.run?.takeUnless { it.running } ?: l.run?.copy(failed = "Cancelled"))
        }
    }

    /** The whole update against the simulator; real hardware is never touched. */
    fun rehearse(target: FirmwareTarget) {
        val pkg = now(target)?.selected
        val why = when {
            pkg == null -> "Pick a package first"
            pkg.problems.isNotEmpty() -> pkg.problems.first()
            jobs[target]?.isActive == true -> "Wait for the current download or run to finish"
            else -> null
        }
        if (actions.refused(REHEARSE, why) || pkg == null) return
        startRun(target, pkg, onSimulator = true, backend.rehearse(pkg))
    }

    /** Shows the per-run phrase to type; refused while real updates are off. */
    fun prepareRealFlash(target: FirmwareTarget) {
        if (actions.refused(REAL, realProblem(target, checkPhrase = false))) return
        val pkg = now(target)?.selected ?: return
        edit(target) { it.copy(phrase = "update ${target.label.lowercase()} to ${pkg.version ?: pkg.fileName} ${code()}", typed = "") }
    }

    fun typeConfirmation(target: FirmwareTarget, text: String) = edit(target) { it.copy(typed = text) }

    /** Real hardware, behind every gate; the phrase is used up whether the run succeeds or not. */
    fun flashReal(target: FirmwareTarget) {
        if (actions.refused(REAL, realProblem(target, checkPhrase = true))) return
        val ui = now(target) ?: return
        val pkg = ui.selected ?: return
        val consent = RealFlashConsent(pkg.id, ui.phrase.orEmpty(), ui.typed)
        edit(target) { it.copy(phrase = null, typed = "") }
        startRun(target, pkg, onSimulator = false, backend.flash(pkg, consent))
    }

    fun dismissNotice() = actions.dismiss()

    /** Every gate for real hardware, in the order the user meets them; null when all pass. */
    private fun realProblem(target: FirmwareTarget, checkPhrase: Boolean): String? {
        val ui = now(target) ?: return "Not available here"
        val pkg = ui.selected
        return when {
            !backend.realFlashEnabled -> REAL_OFF
            pkg == null -> "Pick a package first"
            pkg.problems.isNotEmpty() -> pkg.problems.first()
            pkg.warnings.isNotEmpty() -> pkg.warnings.first()
            !ui.rehearsed -> "Run this package on the simulator first"
            !ui.checksPassed -> "Every safety check must pass first"
            jobs[target]?.isActive == true -> "Wait for the current download or run to finish"
            checkPhrase && (ui.phrase == null || ui.typed.trim() != ui.phrase) -> "Type the confirmation exactly as shown"
            else -> null
        }
    }

    private fun startRun(target: FirmwareTarget, pkg: FirmwarePackage, onSimulator: Boolean, events: Flow<FlashEvent>) {
        edit(target) { it.copy(run = RunUi(pkg.id, onSimulator)) }
        jobs[target] = scope.launch {
            try {
                events.collect { e -> edit(target) { it.copy(run = it.run?.after(e)) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit(target) { it.copy(run = it.run?.copy(failed = e.message ?: "error")) }
            }
            edit(target) { l ->
                val run = l.run?.let { if (it.running) it.copy(failed = "Stopped before the end") else it }
                l.copy(run = run, rehearsed = if (run?.done == true && onSimulator) l.rehearsed + pkg.id else l.rehearsed)
            }
        }
    }

    private suspend fun collectDownload(t: FirmwareTarget, release: EvenRelease, approval: EvenServersApproval) {
        try {
            backend.download(release, approval).collect { e ->
                when (e) {
                    is DownloadEvent.Progress -> edit(t) { it.copy(download = DownloadUi(release.version, e.received, e.total ?: release.sizeBytes)) }
                    is DownloadEvent.Done -> {
                        edit(t) { it.copy(download = null, selected = e.pkg.id, phrase = null, typed = "") }
                        actions.report(DOWNLOAD, Outcome.Ok("Downloaded ${release.version}"))
                    }
                    is DownloadEvent.Failed -> edit(t) { it.copy(download = it.download?.copy(failed = e.outcome)) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            edit(t) { it.copy(download = it.download?.copy(failed = Outcome.Failed(e.message ?: "error"))) }
        }
    }

    /**
     * [t]'s section as it is right now: the packages and what the model keeps are read directly, so an action right
     * after an edit (typing, then Update) sees that edit; only the checks come through [state]. Null for a target
     * this platform does not update.
     */
    private fun now(t: FirmwareTarget): TargetUi? {
        if (t !in targets) return null
        return section(t, backend.packages.value, local.value.getValue(t)).copy(checks = state.value.target(t)?.checks.orEmpty())
    }

    private fun section(t: FirmwareTarget, all: List<FirmwarePackage>, l: Local): TargetUi {
        val pkgs = all.filter { it.target == t }
        val selected = pkgs.firstOrNull { it.id == l.selected } ?: pkgs.firstOrNull()
        return TargetUi(
            target = t, packages = pkgs, selected = selected, even = l.even, download = l.download, run = l.run,
            rehearsed = selected != null && selected.id in l.rehearsed, phrase = l.phrase, typed = l.typed,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun checksOf(t: FirmwareTarget): Flow<List<SafetyCheck>> =
        sections.map { it[t]?.selected }.distinctUntilChanged().flatMapLatest { pkg ->
            if (pkg == null) flowOf(emptyList()) else backend.checks(pkg)
        }

    private fun edit(t: FirmwareTarget, change: (Local) -> Local) = local.update { it + (t to change(it.getValue(t))) }

    companion object {
        const val IMPORT = "Import a package"
        const val FORGET = "Remove the package"
        const val CHECK = "Check Even's servers"
        const val DOWNLOAD = "Download"
        const val REHEARSE = "Run on the simulator"
        const val REAL = "Update real hardware"
        const val REAL_OFF = "Updating real hardware is turned off in this version"
    }
}

/** The run after [e]; a failure or the last step ends it. */
internal fun RunUi.after(e: FlashEvent): RunUi = when (e) {
    is FlashEvent.Step -> copy(step = e.step)
    is FlashEvent.Sending -> copy(step = FlashStep.SendingFile, sent = e.sent, total = e.total)
    is FlashEvent.Failed -> copy(step = e.step, failed = e.detail)
}
