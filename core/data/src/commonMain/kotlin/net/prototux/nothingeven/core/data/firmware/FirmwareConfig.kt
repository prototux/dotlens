package net.prototux.nothingeven.core.data.firmware

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * `[firmware]` (PLAN §5 P7). [realFlashEnabled] is one of the three locks on flashing real glasses or a real ring
 * (`RealFlash` in `:core:device`): off by default, and while the build switch is off it changes nothing. The safety
 * thresholds (battery, link quality) are fixed in code on purpose and have no setting.
 */
@Serializable
data class FirmwareConfig(
    @SerialName("real_flash_enabled") val realFlashEnabled: Boolean = false,
)
