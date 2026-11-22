package net.prototux.nothingeven.ui.devices

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.Outcome
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

data class ScanUi(val running: Boolean = false, val results: ScanResults = ScanResults(), val error: String? = null)

data class DevicesUi(
    val mode: BackendMode = BackendMode.Bluetooth,
    val modes: Set<BackendMode> = emptySet(),
    val backendError: String? = null,
    val pairing: Pairing? = null,
    val scan: ScanUi = ScanUi(),
    val actions: ActionStatus = ActionStatus(),
)

/** Scan, pair and forget glasses and ring, and pick the backend (Bluetooth or simulator). */
class DevicesModel(
    private val graph: AppGraph,
    private val scope: CoroutineScope,
    private val scanDuration: Duration = DEFAULT_SCAN,
) {
    private val actions = ActionTracker(scope)
    private val devices = graph.devices
    private val scanState = MutableStateFlow(ScanUi())
    private var scanJob: Job? = null

    /** Bumped by every start/stop, so a cancelled scan's cleanup cannot end a newer one. */
    private var scanGeneration = 0

    val state: StateFlow<DevicesUi> =
        combine(devices.mode, devices.backendError, devices.pairing, scanState, actions.status) { mode, error, p, scan, a ->
            DevicesUi(mode, devices.modes, error, p, scan, a)
        }.stateIn(scope, SharingStarted.Eagerly, DevicesUi(modes = devices.modes))

    fun startScan() {
        stopScan()
        val generation = ++scanGeneration
        scanState.value = ScanUi(running = true)
        val seen = mutableMapOf<BdAddr, Advert>()
        scanJob = scope.launch {
            var error: String? = null
            try {
                withTimeoutOrNull(scanDuration) {
                    devices.scan().collect { a ->
                        seen[a.addr] = a
                        scanState.update { it.copy(results = Discovery.group(seen.values)) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Scan failed"
            } finally {
                if (generation == scanGeneration) scanState.update { it.copy(running = false, error = error) }
            }
        }
    }

    fun stopScan() {
        scanGeneration++
        scanJob?.cancel()
        scanJob = null
        scanState.update { it.copy(running = false) }
    }

    fun pair(candidate: GlassesCandidate) {
        val left = candidate.left
        val right = candidate.right
        if (left == null || right == null) {
            actions.report(PAIR_GLASSES, Outcome.Failed("Both lenses must be found before pairing"))
            return
        }
        stopScan()
        actions.run(PAIR_GLASSES) { devices.pairGlasses(left.addr, right.addr) }
    }

    fun pairRing(ring: Advert) {
        stopScan()
        actions.run(PAIR_RING) { devices.pairRing(ring.addr) }
    }

    fun forgetGlasses() = actions.run(FORGET_GLASSES) { devices.forgetGlasses() }

    fun forgetRing() = actions.run(FORGET_RING) { devices.forgetRing() }

    fun setMode(mode: BackendMode) {
        if (mode == devices.mode.value) return
        stopScan()
        scanState.value = ScanUi()
        actions.run(SWITCH_MODE) { devices.setMode(mode) }
    }

    fun dismissNotice() = actions.dismiss()

    companion object {
        val DEFAULT_SCAN: Duration = 15.seconds
        const val PAIR_GLASSES = "Pair glasses"
        const val PAIR_RING = "Pair ring"
        const val FORGET_GLASSES = "Forget glasses"
        const val FORGET_RING = "Forget ring"
        const val SWITCH_MODE = "Switch backend"
    }
}
