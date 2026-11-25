package net.prototux.nothingeven.core.device

/**
 * A firmware package's bytes as read from the package store; the port or DFU engine checks it fits the device
 * before sending anything. Used by `firmware.OtaPort` and `firmware.RingDfuEngine`.
 */
class FirmwareImage(val version: String, val bytes: ByteArray) {
    override fun toString(): String = "FirmwareImage($version, ${bytes.size} B)"
}
