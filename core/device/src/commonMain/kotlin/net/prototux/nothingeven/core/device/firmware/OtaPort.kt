package net.prototux.nothingeven.core.device.firmware

import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.device.FirmwareImage
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey

/**
 * Glasses firmware update over the device's own OTA service (G2: SIDs 192/193, `ota_transmit.proto`). Replaces
 * the unused P0 placeholder `FirmwarePort` for this purpose: it adds the target, the real-flash authorization,
 * resume and typed failures.
 */
interface OtaPort : Port {
    /** Derived from the radio ([flashTargetOf]), never configured. */
    val target: FlashTarget

    /**
     * Cold flow: collecting starts the update, cancelling aborts it (the device keeps what it acknowledged, so a
     * later [OtaRequest.resumeFrom] can continue). Ends with [OtaProgress.Done] or [OtaProgress.Failed]. On
     * [FlashTarget.Hardware] it needs [authorization] and refuses in this version whatever is passed.
     */
    fun install(request: OtaRequest, authorization: RealFlashAuthorization?): Flow<OtaProgress>

    companion object Key : PortKey<OtaPort>("ota")
}

class OtaRequest(
    val image: FirmwareImage,
    /** From inspection: false refuses on hardware. */
    val headerDecoded: Boolean,
    /** Byte offset the device acknowledged in an earlier run; the device answers where it really continues. */
    val resumeFrom: Long = 0,
) {
    init {
        require(resumeFrom in 0L..image.bytes.size.toLong()) { "resumeFrom $resumeFrom outside the image" }
    }

    override fun toString(): String = "OtaRequest($image, headerDecoded=$headerDecoded, resumeFrom=$resumeFrom)"
}

enum class OtaStep { Start, Information, Transfer, ResultCheck, Rebooting }

sealed interface OtaProgress {
    data class Step(val step: OtaStep) : OtaProgress

    /** [sent] bytes acknowledged by the device. */
    data class Transferring(val sent: Long, val total: Long) : OtaProgress

    /** The device verified the image and restarts into it. */
    data class Done(val version: String) : OtaProgress

    /** [resumeAt] is where a new run may continue; null when it must start over (or not at all). */
    data class Failed(val failure: OtaFailure, val detail: String, val resumeAt: Long?) : OtaProgress
}

/**
 * Why an update stopped. The device-side reasons follow `eOTATransmitRsp`; what each code means on real glasses is
 * inferred from its name, unverified until capture C16. [resumable]: a new run can continue from the last
 * acknowledged offset.
 */
enum class OtaFailure(val resumable: Boolean) {
    /** OTA_RECV_RSP_HEADER_ERR: the device rejected the image header. */
    HeaderRejected(false),

    /** OTA_RECV_RSP_PATH_ERR: the device rejected the target path or component. */
    PathRejected(false),

    /** OTA_RECV_RSP_CRC_ERR on a chunk, after the retries. */
    CrcMismatch(true),

    /** OTA_RECV_RSP_TIMEOUT: the device gave up waiting for data. */
    DeviceTimeout(true),

    /** OTA_RECV_RSP_NO_RESOURCES: no room or memory for the image. */
    NoResources(false),

    /** OTA_RECV_RSP_FLASH_WRITE_ERR. */
    FlashWriteError(false),

    /** OTA_RECV_RSP_CHECK_FAIL: the whole-image check failed; a new run starts from zero. */
    CheckFailed(false),

    /** OTA_RECV_RSP_UPDATING as an answer to START: an update is already running on the device. */
    AlreadyUpdating(false),

    /** OTA_RECV_RSP_SYS_RESTART before the check: the device restarted mid-transfer. */
    DeviceRestarted(true),

    /** OTA_RECV_RSP_FAIL. */
    DeviceFailed(false),

    /** The device did not answer in time. */
    NoReply(true),

    /** The link dropped. */
    LinkLost(true),

    /** Answer that breaks the protocol (unknown code, offset outside the image). */
    Protocol(false),

    /** Another install is running on this port. */
    Busy(false),

    /** Refused before any frame: real hardware, see [RealFlash]. */
    Refused(false),
}
