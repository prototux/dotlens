package net.prototux.dotlens.platform.android.dfu

import net.prototux.dotlens.core.device.firmware.RealFlash
import net.prototux.dotlens.core.device.firmware.RealFlashAuthorization
import net.prototux.dotlens.core.device.firmware.RingDfuFailure
import net.prototux.dotlens.core.device.firmware.RingDfuProgress

/**
 * Why a real ring DFU must not start, or null when it may: the build switch and an unused authorization are both
 * required. The authorization is consumed only when everything else holds, so a refused run does not use it up.
 */
internal fun realFlashRefusal(authorization: RealFlashAuthorization?): RingDfuProgress.Failed? {
    val reasons = buildList {
        if (!RealFlash.BUILD_ENABLED) add("real flashing is disabled in this build")
        if (authorization == null) add("no confirmation for this run")
    }
    if (reasons.isNotEmpty()) return RingDfuProgress.Failed(RingDfuFailure.Refused, null, reasons.joinToString("; "))
    return if (authorization?.consume() == true) null
    else RingDfuProgress.Failed(RingDfuFailure.Refused, null, "this confirmation was already used")
}
