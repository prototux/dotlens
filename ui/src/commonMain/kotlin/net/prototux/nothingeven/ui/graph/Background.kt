package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.StateFlow

/** D50: the devices that get an Android companion association of their own. */
enum class CompanionDevice { Glasses, Ring }

/** Where one device's companion association stands. */
enum class CompanionPhase {
    /** Nothing to associate: the device is not paired with the app. */
    NotPaired,
    NotAssociated,

    /** Android's companion dialog is up (or searching for the device). */
    Asking,
    Associated,

    /** The user said no in the dialog, or dismissed it. */
    Declined,

    /** The dialog searched and did not find the device. */
    NotFound,
    Failed,
}

data class CompanionStatus(val phase: CompanionPhase, val detail: String? = null)

data class BackgroundState(
    /** False until the platform has been read once; the screens show nothing definite before that. */
    val loaded: Boolean = false,
    /** This phone offers companion associations (Android: `FEATURE_COMPANION_DEVICE_SETUP`). */
    val companionSupported: Boolean = false,
    val glasses: CompanionStatus = CompanionStatus(CompanionPhase.NotPaired),
    val ring: CompanionStatus = CompanionStatus(CompanionPhase.NotPaired),
    /** The system does not optimise the app's battery use (an association with the background permission does the same). */
    val batteryUnrestricted: Boolean = false,
) {
    fun of(device: CompanionDevice): CompanionStatus = when (device) {
        CompanionDevice.Glasses -> glasses
        CompanionDevice.Ring -> ring
    }
}

/**
 * D50: what lets the link run and come back in the background. Android: a companion association per device
 * (background start, battery exemption, presence observation), or the "Unrestricted battery" prompt as the fallback.
 * Desktop has nothing to allow ([AppGraph.background] is null there).
 */
interface BackgroundAccess {
    val state: StateFlow<BackgroundState>

    /** Shows the system's companion dialog for the paired [device] (the app must be in the foreground). */
    suspend fun associate(device: CompanionDevice): Outcome

    /** Shows the system's prompt to stop optimising the app's battery use. */
    suspend fun requestUnrestrictedBattery(): Outcome

    /** Reads the associations and the battery exemption again (the user may have changed them in the system settings). */
    suspend fun refresh()
}
