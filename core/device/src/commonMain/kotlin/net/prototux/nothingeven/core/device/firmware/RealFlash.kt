package net.prototux.nothingeven.core.device.firmware

import kotlin.concurrent.Volatile

/**
 * The gate in front of every code path that would write firmware to real glasses or a real ring (PLAN §5 P7,
 * H7). Three conditions, all required: the build switch [BUILD_ENABLED], the config flag
 * `[firmware] real_flash_enabled`, and a phrase the user types for this one run. Only [authorize] creates a
 * [RealFlashAuthorization], and each authorization works once.
 *
 * Architect decision: no real G2 OTA frame before capture C16 of an official update, and the first real flash of
 * either device only after the user's explicit OK. Until then [BUILD_ENABLED] stays false and the real paths
 * refuse whatever the config and the phrase say.
 */
object RealFlash {
    /** Build-time switch for real flashing. False in this version; flipping it is the architect's decision. */
    const val BUILD_ENABLED: Boolean = false

    /** What the UI shows wherever a real flash would start. */
    const val NOTICE: String =
        "Flashing real glasses or a real ring is disabled in this version. It stays off until an official update " +
            "has been captured and checked (capture C16) and you have given your OK. Updates run against the " +
            "simulator only."

    /** The phrase the user types to confirm one real flash, e.g. `FLASH GLASSES 2.4.2.10`. */
    fun phrase(device: FirmwareDevice, version: String?): String =
        "FLASH ${device.name.uppercase()} ${version ?: "UNKNOWN"}"

    /** Grants one real flash when the build switch, [configEnabled] and the typed phrase all agree. */
    fun authorize(configEnabled: Boolean, expected: String, typed: String): RealFlashDecision =
        decide(BUILD_ENABLED, configEnabled, expected, typed)

    /** [authorize] with the build switch as a parameter, so tests cover the granting branch. */
    internal fun decide(buildEnabled: Boolean, configEnabled: Boolean, expected: String, typed: String): RealFlashDecision {
        val reasons = buildList {
            if (!buildEnabled) add("real flashing is disabled in this build")
            if (!configEnabled) add("[firmware] real_flash_enabled is off")
            if (typed.trim() != expected) add("the typed confirmation does not match \"$expected\"")
        }
        return if (reasons.isEmpty()) RealFlashDecision.Granted(RealFlashAuthorization(expected)) else RealFlashDecision.Refused(reasons)
    }
}

sealed interface RealFlashDecision {
    class Granted(val authorization: RealFlashAuthorization) : RealFlashDecision

    data class Refused(val reasons: List<String>) : RealFlashDecision
}

/**
 * Proof that the user confirmed one real flash. Created only by [RealFlash]; an engine calls [consume] before its
 * first frame, so the same confirmation cannot start a second run. Engines run one install at a time, so the
 * unsynchronised flag is enough.
 */
class RealFlashAuthorization internal constructor(val phrase: String) {
    @Volatile
    private var used = false

    /** True the first time only. */
    fun consume(): Boolean {
        if (used) return false
        used = true
        return true
    }

    override fun toString(): String = "RealFlashAuthorization(${if (used) "used" else "unused"})"
}
