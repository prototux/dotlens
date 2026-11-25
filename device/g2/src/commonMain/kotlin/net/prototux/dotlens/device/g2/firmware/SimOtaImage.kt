package net.prototux.nothingeven.device.g2.firmware

/**
 * OUR placeholder G2 image for the simulator, so the OTA flow runs end to end before the real `BleG2OtaHeader`
 * layout is known (C16). It is not Even's format and real glasses would reject it; inspection marks it
 * simulator-only. Layout (little-endian):
 *
 * `"NESIMOTA" | layout 1 | model len u8 | model | version len u8 | version | payload crc32 u32 | payload len u32 | payload`
 */
object SimOtaImage {
    val MAGIC: ByteArray = "NESIMOTA".encodeToByteArray()
    const val LAYOUT = 1

    class Header(val model: String, val version: String, val payloadCrc32: Long, val payloadSize: Long, val headerSize: Int)

    /** A placeholder image around [payload]. */
    fun build(model: String, version: String, payload: ByteArray): ByteArray {
        val m = model.encodeToByteArray()
        val v = version.encodeToByteArray()
        require(m.size <= 0xFF && v.size <= 0xFF) { "model and version must fit 255 bytes" }
        val head = MAGIC + byteArrayOf(LAYOUT.toByte(), m.size.toByte()) + m + byteArrayOf(v.size.toByte()) + v +
            u32(OtaCrc.crc32(payload)) + u32(payload.size.toLong())
        return head + payload
    }

    /** Null when [bytes] is not a well-formed placeholder image (bad magic, truncation or payload CRC). */
    fun parse(bytes: ByteArray): Header? {
        if (bytes.size < MAGIC.size + 2 || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null
        var at = MAGIC.size
        if (bytes[at++].toInt() != LAYOUT) return null
        val model = string(bytes, at) ?: return null
        at += 1 + model.second
        val version = string(bytes, at) ?: return null
        at += 1 + version.second
        if (bytes.size < at + 8) return null
        val crc = OtaWire.readU32(bytes, at)
        val size = OtaWire.readU32(bytes, at + 4)
        at += 8
        if (bytes.size.toLong() - at != size || OtaCrc.crc32(bytes, at, bytes.size) != crc) return null
        return Header(model.first, version.first, crc, size, at)
    }

    private fun string(b: ByteArray, at: Int): Pair<String, Int>? {
        if (at >= b.size) return null
        val len = b[at].toInt() and 0xFF
        if (at + 1 + len > b.size) return null
        return b.copyOfRange(at + 1, at + 1 + len).decodeToString() to len
    }

    private fun u32(v: Long) = ByteArray(4) { i -> ((v ushr (8 * i)) and 0xFF).toByte() }
}
