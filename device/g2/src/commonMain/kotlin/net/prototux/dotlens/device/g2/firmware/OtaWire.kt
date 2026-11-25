package net.prototux.nothingeven.device.g2.firmware

import g2.ota_transmit.eOTATransmitCID
import g2.ota_transmit.eOTATransmitRsp

/**
 * The G2 OTA service on SIDs 192 (commands, answers, notifies) and 193 (image data). The SIDs and the command and
 * answer codes are from `service_id_def.proto` and `ota_transmit.proto` (2.4.1); `ota_transmit.proto` has enums
 * only, so **the byte layout below is OUR PLACEHOLDER**, invented for the simulator and taken from no capture. It
 * is binary, after the file service on SIDs 196/197 (the manifest marks 192/193 as non-protobuf):
 *
 * - START `[cid 0]`; INFORMATION `[cid 1 | size u32 | crc32 u32 | resume offset u32]`;
 *   RESULT_CHECK `[cid 3 | crc32 u32]`, all on 192.
 * - Data on 193: `[offset u32 | bytes]`, answered on 192 by FILE `[cid 2 | rsp | next offset u32]`.
 * - Answers `[cid | rsp]`, plus the offset the device continues from for INFORMATION and FILE.
 * - NOTIFY (192, notify flag) `[cid 4 | rsp | percent]`.
 *
 * Integers are little-endian like the file service's. [CONFIRMED_BY_CAPTURE] stays false until the layout is
 * replaced by the one decoded from capture C16; while it is false the hardware path refuses to run.
 */
object OtaWire {
    /** `UX_OTA_TRANSMIT_CMD_ID`. */
    const val CMD_SID = 192

    /** `UX_OTA_TRANSMIT_RAW_DATA_ID`. */
    const val DATA_SID = 193

    /** Whether this layout matches a capture of an official update. It does not. */
    const val CONFIRMED_BY_CAPTURE = false

    /** Image bytes per data frame. Ours: fits five AA packets and keeps one retry cheap. */
    const val CHUNK = 1024

    private const val U32_MAX = 0xFFFF_FFFFL

    fun start(): ByteArray = byteArrayOf(eOTATransmitCID.OTA_TRANSMIT_START.value.toByte())

    fun information(size: Long, crc32: Long, resumeFrom: Long): ByteArray = ByteArray(13).apply {
        this[0] = eOTATransmitCID.OTA_TRANSMIT_INFORMATION.value.toByte()
        putU32(1, size)
        putU32(5, crc32)
        putU32(9, resumeFrom)
    }

    fun data(offset: Long, chunk: ByteArray): ByteArray = ByteArray(4 + chunk.size).apply {
        putU32(0, offset)
        chunk.copyInto(this, 4)
    }

    fun resultCheck(crc32: Long): ByteArray = ByteArray(5).apply {
        this[0] = eOTATransmitCID.OTA_TRANSMIT_RESULT_CHECK.value.toByte()
        putU32(1, crc32)
    }

    /** One frame from the glasses on SID 192. [rsp] is null for a code `ota_transmit.proto` does not list. */
    class Frame(
        val cid: eOTATransmitCID?,
        val rsp: eOTATransmitRsp?,
        val rspValue: Int,
        /** The offset (INFORMATION, FILE) or percentage (NOTIFY); null when absent. */
        val value: Long?,
        val notify: Boolean,
    ) {
        override fun toString(): String = "OtaFrame($cid, ${rsp ?: rspValue}, $value${if (notify) ", notify" else ""})"
    }

    /** Null when [payload] is shorter than `[cid, rsp]`. */
    fun parse(payload: ByteArray, notify: Boolean): Frame? {
        if (payload.size < 2) return null
        val cid = payload[0].toInt() and 0xFF
        val rsp = payload[1].toInt() and 0xFF
        val value = when {
            payload.size >= 6 -> readU32(payload, 2)
            payload.size == 3 -> (payload[2].toLong() and 0xFF)
            else -> null
        }
        return Frame(eOTATransmitCID.fromValue(cid), eOTATransmitRsp.fromValue(rsp), rsp, value, notify)
    }

    internal fun readU32(b: ByteArray, at: Int): Long =
        (0..3).fold(0L) { acc, i -> acc or ((b[at + i].toLong() and 0xFF) shl (8 * i)) }

    private fun ByteArray.putU32(at: Int, v: Long) {
        require(v in 0..U32_MAX) { "$v does not fit 32 bits" }
        for (i in 0..3) this[at + i] = ((v ushr (8 * i)) and 0xFF).toByte()
    }
}
