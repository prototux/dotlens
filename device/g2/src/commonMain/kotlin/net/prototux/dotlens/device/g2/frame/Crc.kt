package net.prototux.nothingeven.device.g2.frame

/**
 * The four checksums the G2 and R1 use. Ported from evenapp v1 `protocol/Frame.kt`, `protocol/V2.kt`
 * and `python/eveng2/protocol/ring_frame.py`.
 */
object Crc {
    /** CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF): AA envelope, over the payload only (`G2_BLE_PROTOCOL.md` §2). */
    fun crc16Ccitt(data: ByteArray, init: Int = 0xFFFF): Int {
        var crc = init
        for (b in data) crc = ((crc shl 8) and 0xFFFF) xor CCITT_TABLE[((crc ushr 8) xor (b.toInt() and 0xFF)) and 0xFF]
        return crc
    }

    /** CRC-16/MODBUS (reflected poly 0xA001, init 0xFFFF): the ring's inner frame (`RING.md` Framing). */
    fun crc16Modbus(data: ByteArray): Int {
        var crc = 0xFFFF
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
        }
        return crc
    }

    /**
     * Canonical CRC-32C (Castagnoli, reflected 0x82F63B78, init and xor-out 0xFFFFFFFF): the ring's batch id.
     * `RING.md` notes the upstream description ("init 0, no xorout") does not give CRC-32C; the canonical
     * parameters do, and v1 used them against the ring.
     */
    fun crc32c(data: ByteArray): Long {
        var crc = 0xFFFFFFFFL
        for (b in data) {
            crc = crc xor (b.toLong() and 0xFF)
            repeat(8) { crc = if (crc and 1L != 0L) (crc ushr 1) xor 0x82F63B78L else crc ushr 1 }
        }
        return crc xor 0xFFFFFFFFL
    }

    /**
     * The Even File Service variant: Castagnoli poly 0x1EDC6F41, MSB-first, seed 0, no final xor
     * (`PROTOCOL_NATIVE.md` §10 / v1 `FileSvc.crc32cMsb`). Not the same function as [crc32c].
     */
    fun crc32cMsb(data: ByteArray): Long {
        var crc = 0L
        for (b in data) {
            crc = crc xor ((b.toLong() and 0xFF) shl 24)
            repeat(8) {
                crc = if (crc and 0x80000000L != 0L) ((crc shl 1) xor 0x1EDC6F41L) else (crc shl 1)
                crc = crc and 0xFFFFFFFFL
            }
        }
        return crc
    }

    private val CCITT_TABLE = IntArray(256) { i ->
        var crc = i shl 8
        repeat(8) { crc = (if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1) and 0xFFFF }
        crc
    }
}
