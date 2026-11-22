package net.prototux.nothingeven.core.sim.firmware

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.sim.SimEnv

/**
 * Failure injection and state of the simulated OTA service (`GlassesSim.ota`). Codes are `eOTATransmitRsp` values
 * (`ota_transmit.proto`); a script answers the next [times] requests of its step, chunks from [fromOffset] on.
 */
class OtaSim internal constructor(private val env: SimEnv, private val service: OtaService) {
    val view: StateFlow<OtaView> = service.view.asStateFlow()

    /** The glasses answer [step] with [rsp] instead of their own answer. */
    suspend fun answer(step: OtaSimStep, rsp: Int, times: Int = 1, fromOffset: Long = 0) =
        env.locked { service.script(step, rsp, times, fromOffset) }

    /** The glasses do not answer [step]. */
    suspend fun mute(step: OtaSimStep, times: Int = 1, fromOffset: Long = 0) =
        env.locked { service.script(step, null, times, fromOffset) }

    /** The glasses restart on the first chunk at or past [offset], notifying SYS_RESTART and losing the partial image. */
    suspend fun restartDuringTransfer(offset: Long) = env.locked { service.restartAt = offset }

    /** Largest image the glasses accept; above it INFORMATION answers NO_RESOURCES. */
    suspend fun setCapacity(bytes: Long) = env.locked { service.capacity = bytes }
}
