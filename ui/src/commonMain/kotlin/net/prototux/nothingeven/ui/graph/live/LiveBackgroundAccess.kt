package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.ui.graph.BackgroundAccess
import net.prototux.nothingeven.ui.graph.BackgroundState
import net.prototux.nothingeven.ui.graph.CompanionDevice
import net.prototux.nothingeven.ui.graph.CompanionPhase
import net.prototux.nothingeven.ui.graph.CompanionStatus
import net.prototux.nothingeven.ui.graph.Outcome

/** One device to associate: which one and the address the association is made for. */
data class CompanionTarget(val device: CompanionDevice, val addr: BdAddr)

/** How Android's companion dialog ended. */
sealed interface AssociateResult {
    data object Associated : AssociateResult

    /** Rejected, or dismissed (back, outside the dialog, screen locked). */
    data object Declined : AssociateResult

    /** The dialog's search ended without finding the device. */
    data object NotFound : AssociateResult

    data class Failed(val reason: String) : AssociateResult
}

/**
 * The platform's companion device manager as [LiveBackgroundAccess] uses it. Android implements it on
 * `CompanionDeviceManager` and `PowerManager`; the calls never throw.
 */
interface CompanionDevices {
    /** The phone offers companion associations at all. */
    val supported: Boolean

    /** The addresses this app holds an association for. */
    suspend fun associated(): Set<BdAddr>

    /** Shows the companion dialog for [target] and returns once it ended. Needs the app in the foreground. */
    suspend fun associate(target: CompanionTarget): AssociateResult

    /** Removes this app's association with [addr]; false when there was none or it failed. */
    suspend fun disassociate(addr: BdAddr): Boolean

    /** Asks the system to wake the app's companion service when [addr] comes into range; false when refused. */
    suspend fun observe(addr: BdAddr): Boolean

    fun batteryUnrestricted(): Boolean

    /** Shows the "stop optimising battery" prompt and returns once it closed. */
    suspend fun requestUnrestrictedBattery(): Outcome
}

/**
 * D50 on top of a [CompanionDevices]: the glasses and the ring are associated one dialog each, from the paired
 * addresses in [pairing] (the phone's Bluetooth pairing, never the simulator's), and observed for presence. The
 * association is not saved by the app: Android keeps it, and it is matched to the pairing by address, so the
 * pairing file is unchanged.
 *
 * A device dropped from the pairing (Forget in Devices, or paired again with another address) is disassociated,
 * which also stops its presence observation. Only a change seen while the app runs counts: the value the flow
 * starts with is never taken as "forgotten", so a pairing still being read at start cannot remove anything.
 * An association left from a forget the app did not see (a crash in between) stays until the device is paired
 * and forgotten again, or removed in the system settings.
 */
class LiveBackgroundAccess(
    private val pairing: StateFlow<Pairing?>,
    private val companion: CompanionDevices,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
) : BackgroundAccess {
    private val associated = MutableStateFlow<Set<BdAddr>>(emptySet())
    private val battery = MutableStateFlow(false)
    private val loaded = MutableStateFlow(false)

    /** A dialog's outcome for one device, valid only while that device keeps [addr]. */
    private data class Asked(val addr: BdAddr, val status: CompanionStatus)

    private val asked = MutableStateFlow<Map<CompanionDevice, Asked>>(emptyMap())

    override val state: StateFlow<BackgroundState> =
        combine(pairing, associated, asked, battery, loaded) { p, assoc, a, unrestricted, ready ->
            BackgroundState(
                loaded = ready,
                companionSupported = companion.supported,
                glasses = statusOf(CompanionDevice.Glasses, p, assoc, a),
                ring = statusOf(CompanionDevice.Ring, p, assoc, a),
                batteryUnrestricted = unrestricted,
            )
        }.stateIn(scope, SharingStarted.Eagerly, BackgroundState(companionSupported = companion.supported))

    init {
        scope.launch { refresh() }
        scope.launch {
            var previous: Pairing? = null
            var first = true
            pairing.collect { p ->
                val gone = if (first) emptySet() else addresses(previous) - addresses(p)
                first = false
                previous = p
                gone.forEach { forget(it) }
            }
        }
    }

    private fun statusOf(device: CompanionDevice, p: Pairing?, assoc: Set<BdAddr>, a: Map<CompanionDevice, Asked>): CompanionStatus {
        val addr = addressOf(device, p) ?: return CompanionStatus(CompanionPhase.NotPaired)
        if (addr in assoc) return CompanionStatus(CompanionPhase.Associated)
        return a[device]?.takeIf { it.addr == addr }?.status ?: CompanionStatus(CompanionPhase.NotAssociated)
    }

    override suspend fun associate(device: CompanionDevice): Outcome {
        if (!companion.supported) return Outcome.Unsupported(UNSUPPORTED)
        val addr = addressOf(device, pairing.value) ?: return Outcome.Failed("Pair the ${label(device)} first")
        if (addr in associated.value) {
            companion.observe(addr)
            return Outcome.Ok("Already allowed")
        }
        setAsked(device, addr, CompanionStatus(CompanionPhase.Asking))
        val result = try {
            companion.associate(CompanionTarget(device, addr))
        } catch (e: CancellationException) {
            asked.update { it - device }
            throw e
        }
        log("background: association for the ${label(device)} ($addr): $result")
        return when (result) {
            AssociateResult.Associated -> {
                associated.update { it + addr }
                asked.update { it - device }
                if (!companion.observe(addr)) log("background: presence observation refused for $addr")
                battery.value = companion.batteryUnrestricted()
                Outcome.Ok("Allowed: the ${label(device)} reconnect in the background")
            }
            AssociateResult.Declined -> {
                setAsked(device, addr, CompanionStatus(CompanionPhase.Declined))
                Outcome.Failed("Not allowed. You can ask again, or allow Unrestricted battery instead.")
            }
            AssociateResult.NotFound -> {
                setAsked(device, addr, CompanionStatus(CompanionPhase.NotFound, NOT_FOUND))
                Outcome.Failed(NOT_FOUND)
            }
            is AssociateResult.Failed -> {
                setAsked(device, addr, CompanionStatus(CompanionPhase.Failed, result.reason))
                Outcome.Failed(result.reason)
            }
        }
    }

    private fun setAsked(device: CompanionDevice, addr: BdAddr, status: CompanionStatus) = asked.update { it + (device to Asked(addr, status)) }

    override suspend fun requestUnrestrictedBattery(): Outcome {
        if (battery.value || companion.batteryUnrestricted()) {
            battery.value = true
            return Outcome.Ok("Already unrestricted")
        }
        val shown = companion.requestUnrestrictedBattery()
        battery.value = companion.batteryUnrestricted()
        return when {
            battery.value -> Outcome.Ok("Unrestricted battery allowed")
            shown is Outcome.Ok -> Outcome.Failed("Still optimised. Settings > Apps > NothingEven > Battery > Unrestricted does the same.")
            else -> shown
        }
    }

    /** Reads the associations and the battery state; re-asks presence observation for the paired devices that are associated. */
    override suspend fun refresh() {
        try {
            if (companion.supported) {
                val now = companion.associated()
                associated.value = now
                addresses(pairing.value).filter { it in now }.forEach { addr ->
                    if (!companion.observe(addr)) log("background: presence observation refused for $addr")
                }
            }
            battery.value = companion.batteryUnrestricted()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("background: cannot read the companion associations: ${e.message}")
        } finally {
            loaded.value = true
        }
    }

    private suspend fun forget(addr: BdAddr) {
        if (!companion.supported) return
        val removed = companion.disassociate(addr)
        associated.update { it - addr }
        log("background: $addr forgotten, association ${if (removed) "removed" else "not found"}")
    }

    companion object {
        const val UNSUPPORTED = "This phone has no companion device setup; allow Unrestricted battery instead."
        const val NOT_FOUND = "Android did not find it. Keep it on and near the phone, with Bluetooth and Location on, then try again."

        /**
         * The address a device is associated under. The glasses get one association, on the right lens: Android's
         * background privileges belong to the app once it holds any association, both lenses are on together, and the
         * right lens is the one the session talks to first (notifications, heartbeat, I110/I113); one dialog instead of two.
         * The ring has its own (D50), separate from its D49 bond.
         */
        fun addressOf(device: CompanionDevice, p: Pairing?): BdAddr? = when (device) {
            CompanionDevice.Glasses -> p?.lenses?.get(Lens.Right)
            CompanionDevice.Ring -> p?.ring
        }

        fun targets(p: Pairing?): List<CompanionTarget> =
            CompanionDevice.entries.mapNotNull { d -> addressOf(d, p)?.let { CompanionTarget(d, it) } }

        private fun addresses(p: Pairing?): Set<BdAddr> = targets(p).map { it.addr }.toSet()

        fun label(device: CompanionDevice): String = when (device) {
            CompanionDevice.Glasses -> "glasses"
            CompanionDevice.Ring -> "ring"
        }
    }
}
