package net.prototux.nothingeven.core.device

import kotlinx.coroutines.flow.Flow

sealed interface FirmwareProgress {
    data class Transferring(val sent: Long, val total: Long) : FirmwareProgress
    data object Verifying : FirmwareProgress
    data object Done : FirmwareProgress
    data class Failed(val result: PortResult) : FirmwareProgress
}

/** A firmware package as downloaded; the driver checks it fits the device before sending anything. */
class FirmwareImage(val version: String, val bytes: ByteArray) {
    override fun toString(): String = "FirmwareImage($version, ${bytes.size} B)"
}

interface FirmwarePort : Port {
    /** Cold flow: collecting starts the update, cancelling aborts it. Ends with Done or Failed. */
    fun install(image: FirmwareImage): Flow<FirmwareProgress>

    companion object Key : PortKey<FirmwarePort>("firmware")
}
