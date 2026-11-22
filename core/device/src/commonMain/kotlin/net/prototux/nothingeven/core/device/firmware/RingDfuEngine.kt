package net.prototux.nothingeven.core.device.firmware

import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.device.FirmwareImage

/**
 * R1 ring firmware update: Nordic Secure DFU with the package zip (Android: Nordic's Android-DFU-Library; the sim:
 * `:core:sim` `RingDfuSim`). Desktop has none (D22). Supersedes the unused P0 placeholder `DfuEngine` for this
 * purpose: it adds the target and the real-flash authorization.
 */
interface RingDfuEngine {
    val target: FlashTarget

    /**
     * Cold flow: collecting starts the update, cancelling aborts it. Ends with [RingDfuProgress.Done] or
     * [RingDfuProgress.Failed]. On [FlashTarget.Hardware] it needs [authorization] and refuses in this version.
     */
    fun install(image: FirmwareImage, authorization: RealFlashAuthorization?): Flow<RingDfuProgress>
}

sealed interface RingDfuProgress {
    data object Starting : RingDfuProgress

    /** The ring restarts into its bootloader (buttonless DFU). */
    data object EnablingBootloader : RingDfuProgress

    /** A package can hold several parts (SoftDevice + bootloader, then the application). */
    data class Transferring(val part: Int, val parts: Int, val percent: Int) : RingDfuProgress

    data object Validating : RingDfuProgress

    data object Done : RingDfuProgress

    /** [code] is the DFU library's error number when there is one. */
    data class Failed(val failure: RingDfuFailure, val code: Int?, val detail: String) : RingDfuProgress
}

enum class RingDfuFailure {
    /** Refused before contacting the ring: real hardware, see [RealFlash]. */
    Refused,
    InvalidPackage,
    DeviceNotFound,
    LinkLost,

    /** The ring's bootloader rejected a step (Nordic "remote" error). */
    DeviceRejected,
    Aborted,
    Busy,
    Failed,
}
