package net.prototux.nothingeven.device.g2.frame

/**
 * One application message carried by AA packets (`G2_BLE_PROTOCOL.md` §2):
 * `[AA][type][seq][len][pktTotal][pktSerial][sid][flags] payload [crc16 LE on the last packet]`.
 *
 * Header byte 6 is the service id, byte 7 the flags (`PROTOCOL_NATIVE.md` §0.2): `0x20` on a phone
 * request, `0x00` on the glasses' reply, bit 0 on an unsolicited notify, bits 1-4 a result code.
 */
class AaMessage(
    val type: Int,
    val seq: Int,
    val sid: Int,
    val flags: Int,
    val payload: ByteArray,
) {
    val isNotify: Boolean get() = flags and AaFrame.FLAG_NOTIFY != 0

    /** Non-zero when the glasses report an error for this message; such frames carry no usable payload. */
    val resultCode: Int get() = (flags ushr 1) and 0x0F

    override fun equals(other: Any?): Boolean =
        other is AaMessage && other.type == type && other.seq == seq && other.sid == sid &&
            other.flags == flags && other.payload.contentEquals(payload)

    override fun hashCode(): Int = ((type * 31 + seq) * 31 + sid * 256 + flags) * 31 + payload.contentHashCode()

    override fun toString(): String = "AaMessage(${sid.hex2()}-${flags.hex2()} seq=$seq ${payload.size} B)"
}

object AaFrame {
    const val MAGIC = 0xAA
    const val TYPE_CMD = 0x21
    const val TYPE_RSP = 0x12
    const val HEADER_LEN = 8
    const val CRC_LEN = 2

    /** Payload bytes per packet, as the official app splits (`G2_BLE_PROTOCOL.md` §2.1: 4096 B -> 18 packets). */
    const val CHUNK = 232

    /** Largest packet: fits one ATT write at the official MTU 247 (244 B payload). */
    const val MAX_PACKET_LEN = HEADER_LEN + CHUNK + CRC_LEN

    /** pktTotal is one byte. */
    const val MAX_PACKETS = 255
    const val MAX_PAYLOAD = CHUNK * MAX_PACKETS

    /** What the official app sets on every phone request (VERIFIED in `PROTOCOL_NATIVE.md` §0.2). */
    const val FLAG_REQUEST = 0x20

    /**
     * The file service (`c4`/`c5`) is captured with flags `0x00` (`G2_BLE_PROTOCOL.md` §8); v1 kept `0x20`
     * as a fallback setting. Unverified on hardware with this app.
     */
    const val FLAG_FILE = 0x00
    const val FLAG_NOTIFY = 0x01

    /**
     * Splits [payload] into AA packets sharing [seq]. Non-final packets carry no CRC; the last one carries
     * the CRC-16/CCITT of the whole payload (§2.1). An empty payload yields one packet holding only the CRC.
     */
    fun encode(
        sid: Int,
        payload: ByteArray,
        seq: Int,
        flags: Int = FLAG_REQUEST,
        type: Int = TYPE_CMD,
        chunk: Int = CHUNK,
    ): List<ByteArray> {
        require(sid in 0..0xFF) { "sid must be one byte, was $sid" }
        require(chunk in 1..(0xFF - CRC_LEN)) { "chunk must fit the length byte, was $chunk" }
        val total = if (payload.isEmpty()) 1 else (payload.size + chunk - 1) / chunk
        require(total <= MAX_PACKETS) { "payload too large for one AA message (${payload.size} B)" }
        val crc = Crc.crc16Ccitt(payload)
        return List(total) { i ->
            val from = i * chunk
            val part = payload.copyOfRange(from, minOf(from + chunk, payload.size))
            val last = i == total - 1
            val out = ByteArray(HEADER_LEN + part.size + if (last) CRC_LEN else 0)
            out[0] = MAGIC.toByte()
            out[1] = type.toByte()
            out[2] = (seq and 0xFF).toByte()
            out[3] = (part.size + if (last) CRC_LEN else 0).toByte()
            out[4] = total.toByte()
            out[5] = (i + 1).toByte()
            out[6] = sid.toByte()
            out[7] = flags.toByte()
            part.copyInto(out, HEADER_LEN)
            if (last) {
                out[out.size - 2] = (crc and 0xFF).toByte()
                out[out.size - 1] = (crc ushr 8).toByte()
            }
            out
        }
    }
}

internal fun Int.hex2(): String = (this and 0xFF).toString(16).padStart(2, '0')

internal fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

internal fun String.hexToBytes(): ByteArray {
    val clean = filterNot { it.isWhitespace() }
    require(clean.length % 2 == 0) { "odd hex length" }
    return ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
