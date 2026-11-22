package net.prototux.nothingeven.device.g2.frame

/**
 * A one-byte counter that wraps 255 -> 0.
 *
 * Used for the protobuf `msgId`/`magicRandom` (field 2): one global counter across every service and both
 * lenses. The firmware keeps only the low byte (`PROTOCOL_NATIVE.md` §0.2) and silently rejects a frame
 * with a value >= 256 while dropping the app slot (`G2_BLE_PROTOCOL.md` §3, HARDWARE-VERIFIED), so this type
 * can never produce one. (Values 128..255 are two-byte varints too; the official app sends them, §3.)
 * Also used for the AA header seq (byte 2), a separate per-write transport counter.
 */
class ByteCounter(start: Int = 0) {
    private var value: Int = start and 0xFF

    /** Returns the current value and advances. */
    fun next(): Int {
        val v = value
        value = (value + 1) and 0xFF
        return v
    }
}
