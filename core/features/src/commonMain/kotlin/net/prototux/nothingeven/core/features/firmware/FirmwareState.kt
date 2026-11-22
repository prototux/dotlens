package net.prototux.nothingeven.core.features.firmware

import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.PackageInfo

/** An imported package and what inspection found. */
data class PackageEntry(val stored: StoredPackage, val info: PackageInfo)

/** One planned flash: which package, to which device and target, from which offset. */
data class FlashPlan(
    val packageId: String,
    val info: PackageInfo,
    val device: FirmwareDevice,
    val target: FlashTarget,
    val force: Boolean,
    val resumeFrom: Long,
)

enum class FlashStage { Starting, Preparing, Transferring, Verifying, Rebooting }

/** What the firmware screen shows. */
sealed interface FirmwareState {
    data object Idle : FirmwareState

    data class ImportFailed(val reason: String) : FirmwareState

    /** No device, no update service on it, or no such package. */
    data class Unavailable(val reason: String) : FirmwareState

    data class Checking(val packageId: String) : FirmwareState

    /** At least one check blocks; the user fixes it (or forces a downgrade) and prepares again. */
    data class Blocked(val plan: FlashPlan, val checks: List<SafetyCheck>) : FirmwareState

    /** The target is real hardware and real flashing is off in this version: [notice] says so plainly. */
    data class RealFlashDisabled(val plan: FlashPlan, val checks: List<SafetyCheck>, val notice: String) : FirmwareState

    /** Every check passed; nothing is sent before the user confirms. [phrase] must be typed when not null. */
    data class AwaitingConfirmation(val plan: FlashPlan, val checks: List<SafetyCheck>, val phrase: String?) : FirmwareState

    /** [done] of [total] (bytes for the glasses, percent over all parts for the ring) when known. */
    data class Flashing(val plan: FlashPlan, val stage: FlashStage, val done: Long? = null, val total: Long? = null) : FirmwareState

    /**
     * [reason] is plain words (the technical detail goes to the log). [resumeAt] not null: a new run can continue
     * there; null: start over. [ringInBootloader]: the ring was left in its update mode and does not work until an
     * update runs to the end (see [FirmwareFeature]).
     */
    data class Failed(val plan: FlashPlan, val reason: String, val resumeAt: Long?, val ringInBootloader: Boolean = false) : FirmwareState

    data class Aborted(val plan: FlashPlan, val resumeAt: Long?, val ringInBootloader: Boolean = false) : FirmwareState

    data class Done(val plan: FlashPlan) : FirmwareState
}
