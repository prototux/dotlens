package net.prototux.nothingeven.core.device.firmware

/**
 * What an OTA or DFU engine writes to. [Simulator] is the only target that runs in this version; [Hardware]
 * refuses before sending anything (see [RealFlash]).
 */
enum class FlashTarget { Simulator, Hardware }

/**
 * Marker for a radio that reaches simulated devices only (`:core:sim`'s central). The target of a flash is
 * derived from it ([flashTargetOf]) instead of being configured, so a setting can never point the placeholder
 * OTA frames at real glasses.
 */
interface SimulatedRadio

/** [FlashTarget.Simulator] only for a [SimulatedRadio]; everything else is real hardware. */
fun flashTargetOf(radio: Any): FlashTarget = if (radio is SimulatedRadio) FlashTarget.Simulator else FlashTarget.Hardware
