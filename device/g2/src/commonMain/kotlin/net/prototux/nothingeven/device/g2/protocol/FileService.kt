package net.prototux.nothingeven.device.g2.protocol

import net.prototux.nothingeven.device.g2.frame.Crc

/**
 * Even File Service on SIDs 196 (`c4`, commands) and 197 (`c5`, content), right lens, characteristic
 * 7401/7402 (`G2_BLE_PROTOCOL.md` §8, `PROTOCOL_NATIVE.md` §10). Binary, not protobuf.
 *
 * A transfer is three acked phases: START (93 B on c4) -> `[00, status]`; DATA (`[01]` on c4, then the
 * content on c5) -> `[01, status]`; CHECK (`[02]` on c4) -> `[02, status]`. Ported from evenapp v1
 * `protocol/V2.kt` (FileSvc) and `native.py` (file_start).
 */
object FileService {
    const val PHASE_START = 0
    const val PHASE_DATA = 1
    const val PHASE_CHECK = 2

    /** `eEvenFileServiceType`. */
    const val TYPE_WHITELIST = 0
    const val TYPE_NOTIFICATION = 1

    /**
     * v1 sends both the whitelist and each notification under this name and the official app's whitelist push
     * uses it (§8); the name the firmware expects for a notification file is unverified on hardware.
     */
    const val NOTIFY_PATH = "user/notify_whitelist.json"

    const val START_LEN = 93
    private const val NAME_LEN = 80

    val DATA_BEGIN = byteArrayOf(PHASE_DATA.toByte())
    val CHECK = byteArrayOf(PHASE_CHECK.toByte())

    /** `[00 | fileType u32 LE | length u32 LE | crc32c-msb u32 LE | name, 80 B NUL-padded]`. */
    fun start(fileType: Int, content: ByteArray, name: String = NOTIFY_PATH): ByteArray {
        val nameBytes = name.encodeToByteArray()
        require(nameBytes.size < NAME_LEN) { "file name longer than ${NAME_LEN - 1} B" }
        val out = ByteArray(START_LEN)
        out[0] = PHASE_START.toByte()
        out.putU32(1, fileType.toLong())
        out.putU32(5, content.size.toLong())
        out.putU32(9, Crc.crc32cMsb(content))
        nameBytes.copyInto(out, 13)
        return out
    }

    class Ack(val phase: Int, val status: Int) {
        val ok: Boolean get() = status == STATUS_SUCCESS
    }

    /** Null when [payload] is not a `[phase, status]` ack. */
    fun parseAck(payload: ByteArray): Ack? =
        if (payload.size >= 2) Ack(payload[0].toInt() and 0xFF, payload[1].toInt() and 0xFF) else null

    const val STATUS_SUCCESS = 0

    /** `eEvenFileServiceRsp` names, for error details. */
    fun statusName(status: Int): String = when (status) {
        0 -> "SUCCESS"
        1 -> "START_ERR"
        2 -> "DATA_CRC_ERR"
        3 -> "FLASH_WRITE_ERR"
        4 -> "TIMEOUT"
        5 -> "NO_RESOURCES"
        6 -> "RESULT_CHECK_FAIL"
        7 -> "FAIL"
        8 -> "CANCEL"
        else -> "status $status"
    }

    private fun ByteArray.putU32(at: Int, v: Long) {
        for (i in 0..3) this[at + i] = ((v ushr (8 * i)) and 0xFF).toByte()
    }
}
