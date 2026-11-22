package net.prototux.nothingeven.ui.graph

import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.InputSource

/**
 * Acts as the wearer on the simulated G2 and R1 (desktop `--sim`, the Devices screen's simulator mode), so the
 * Console and Home can be checked without hardware. Each call says when the sim did not deliver it.
 */
interface SimulatorControls {
    /** Only delivered while a Hub page is up, as on the firmware; otherwise [Outcome.Failed]. */
    suspend fun input(event: ForwardedInput, source: InputSource?): Outcome

    suspend fun setWorn(worn: Boolean): Outcome

    suspend fun setGlassesBattery(level: Int): Outcome

    suspend fun setRingBattery(level: Int): Outcome

    /** Moves the ring: a sleeping ring wakes and advertises again. */
    suspend fun wakeRing(): Outcome
}
