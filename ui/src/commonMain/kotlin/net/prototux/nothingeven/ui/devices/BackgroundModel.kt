package net.prototux.nothingeven.ui.devices

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.graph.BackgroundAccess
import net.prototux.nothingeven.ui.graph.BackgroundState
import net.prototux.nothingeven.ui.graph.CompanionDevice
import net.prototux.nothingeven.ui.graph.CompanionPhase

/** What one device's row offers. */
enum class RowAction { Allow, Retry }

data class CompanionRow(val device: CompanionDevice, val phase: CompanionPhase, val text: String, val action: RowAction?)

/** The "Unrestricted battery" fallback (D50): not needed, offered, or already in place. */
enum class Fallback { Hidden, Offer, Done }

/** The "Allow background connection" card (first-run step and Devices), derived from [BackgroundState] by [of]. */
data class BackgroundView(
    val loaded: Boolean = false,
    val rows: List<CompanionRow> = emptyList(),
    val fallback: Fallback = Fallback.Hidden,
    /** The link may run in the background one way or the other (an association with the glasses, or the battery exemption). */
    val allowed: Boolean = false,
    val note: String? = null,
) {
    companion object {
        /**
         * The step's state machine. A row: NotAssociated -> Allow; Asking -> wait; Associated -> done; Declined,
         * NotFound or Failed -> Retry. The battery fallback is offered when the companion route is unavailable or
         * did not work for the glasses, and when the glasses are associated but Android still optimises the app
         * (the user changed it in Settings); it shows as done when the exemption is in place without an association.
         */
        fun of(s: BackgroundState): BackgroundView {
            if (!s.loaded) return BackgroundView()
            val glasses = s.glasses.phase
            val rows = if (!s.companionSupported) {
                emptyList()
            } else {
                listOfNotNull(
                    row(CompanionDevice.Glasses, s),
                    row(CompanionDevice.Ring, s).takeIf { s.ring.phase != CompanionPhase.NotPaired },
                )
            }
            val companionOk = s.companionSupported && glasses == CompanionPhase.Associated
            val fallbackUseful = !s.companionSupported || glasses in FAILED || glasses == CompanionPhase.Associated
            val fallback = when {
                s.batteryUnrestricted && !companionOk -> Fallback.Done
                !s.batteryUnrestricted && fallbackUseful -> Fallback.Offer
                else -> Fallback.Hidden
            }
            val note = if (!s.companionSupported) UNSUPPORTED else null
            return BackgroundView(true, rows, fallback, allowed = companionOk || s.batteryUnrestricted, note = note)
        }

        private val FAILED = setOf(CompanionPhase.Declined, CompanionPhase.NotFound, CompanionPhase.Failed)

        private fun row(device: CompanionDevice, s: BackgroundState): CompanionRow {
            val status = s.of(device)
            val name = if (device == CompanionDevice.Glasses) "Glasses" else "Ring"
            val (text, action) = when (status.phase) {
                CompanionPhase.NotPaired -> "$name: pair them first." to null
                CompanionPhase.NotAssociated -> "$name: not allowed yet." to RowAction.Allow
                CompanionPhase.Asking -> "$name: answer Android's dialog (it searches for up to 20 s)." to null
                CompanionPhase.Associated -> "$name: allowed. Android brings the app back when they are in range." to null
                CompanionPhase.Declined -> "$name: not allowed in Android's dialog." to RowAction.Retry
                CompanionPhase.NotFound -> "$name: ${status.detail ?: "Android did not find them."}" to RowAction.Retry
                CompanionPhase.Failed -> "$name: ${status.detail ?: "the dialog failed."}" to RowAction.Retry
            }
            return CompanionRow(device, status.phase, text, action)
        }

        const val UNSUPPORTED = "This phone has no companion device setup."
        const val WHY = "Lets Android keep the glasses connected while the phone is locked, bring the link back after a " +
            "reboot or when you come back in range, and exempts the app from battery optimisation. Android asks once per device."
        const val FALLBACK = "Without it, Android may stop the app in the background. Allowing Unrestricted battery keeps it " +
            "running, but after a reboot the app must be opened once."
    }
}

/** The background card's state holder; [background] is the platform's (null: nothing to allow, the card is hidden). */
class BackgroundModel(private val background: BackgroundAccess, private val scope: CoroutineScope) {
    private val actions = ActionTracker(scope)

    data class Ui(val view: BackgroundView = BackgroundView(), val actions: ActionStatus = ActionStatus())

    val state: StateFlow<Ui> = combine(background.state, actions.status) { s, a -> Ui(BackgroundView.of(s), a) }
        .stateIn(scope, SharingStarted.Eagerly, Ui())

    fun allow(device: CompanionDevice) = actions.run(allowName(device)) { background.associate(device) }

    fun allowBattery() = actions.run(BATTERY) { background.requestUnrestrictedBattery() }

    fun refresh() {
        scope.launch { background.refresh() }
    }

    fun dismissNotice() = actions.dismiss()

    companion object {
        const val BATTERY = "Allow unrestricted battery"

        fun allowName(device: CompanionDevice) = "Allow background connection (${device.name.lowercase()})"
    }
}
