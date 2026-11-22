package net.prototux.nothingeven.core.features.firmware

import net.prototux.nothingeven.core.device.firmware.OtaFailure
import net.prototux.nothingeven.core.device.firmware.RingDfuFailure

/**
 * Update failures in the screen's words. The engines' details name protocol codes (`OTA_RECV_RSP_HEADER_ERR`, Nordic
 * error numbers); those go to the log, the user reads what happened and what to do. A refusal keeps its detail: it
 * is already plain (the [net.prototux.nothingeven.core.device.firmware.RealFlash] reasons).
 */
object FailureWords {
    fun glasses(failure: OtaFailure, detail: String): String = when (failure) {
        OtaFailure.HeaderRejected -> "the glasses did not accept this file as an update they can install"
        OtaFailure.PathRejected -> "the glasses did not accept where this file should go"
        OtaFailure.CrcMismatch -> "parts of the file kept arriving damaged"
        OtaFailure.DeviceTimeout -> "the glasses stopped waiting for the rest of the file"
        OtaFailure.NoResources -> "the glasses have no room for this file"
        OtaFailure.FlashWriteError -> "the glasses could not store the file"
        OtaFailure.CheckFailed -> "the glasses checked the whole file and found it wrong; the next run starts from the beginning"
        OtaFailure.AlreadyUpdating -> "the glasses are already installing an update"
        OtaFailure.DeviceRestarted -> "the glasses restarted during the transfer"
        OtaFailure.DeviceFailed -> "the glasses reported that the update failed"
        OtaFailure.NoReply -> "the glasses stopped answering"
        OtaFailure.LinkLost -> "the connection to the glasses dropped"
        OtaFailure.Protocol -> "the glasses answered in a way this app does not understand"
        OtaFailure.Busy -> "another update is already running"
        OtaFailure.Refused -> detail
    }

    fun ring(failure: RingDfuFailure, detail: String): String = when (failure) {
        RingDfuFailure.Refused -> detail
        RingDfuFailure.InvalidPackage -> "this file is not a ring update package"
        RingDfuFailure.DeviceNotFound -> "the ring did not answer; wake it (tap it) and keep it near the phone"
        RingDfuFailure.LinkLost -> "the connection to the ring dropped"
        RingDfuFailure.DeviceRejected -> "the ring refused a step of the update"
        RingDfuFailure.Aborted -> "the update was stopped"
        RingDfuFailure.Busy -> "another update is already running"
        RingDfuFailure.Failed -> "the ring update failed"
    }

    /** What a ring left in its update mode needs, for the screen. */
    const val RING_RECOVERY =
        "The ring was left in its update mode. It stays there and does not work as a ring until an update finishes. " +
            "Keep it on its charger next to the phone and run the same update again."
}
