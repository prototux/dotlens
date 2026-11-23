package net.prototux.nothingeven.core.sim.ring

/**
 * The R1 framing as the ring checks it, written here independently of :device:g2 so a framing mistake in the
 * driver shows up as an unanswered request instead of agreeing with it (hardware test 1: v1's framing, which
 * the driver and the sim shared, was never answered). Sources: openCFW `r1/docs/protocol.md` §3-§5 (MIT, facts
 * only) and the official app's captured requests (`testdata/vectors/ring_and_file.json`).
 *
 * Fragment: `[index][batch u32 LE][payload]`, batch = CRC-32C MSB-first (poly 0x1EDC6F41, init 0, no xor-out)
 * of the inner frame. Inner frame: `64 module 64 seq(u16) status command sub length(u16) crc(u16) data`;
 * phone→ring CRC = CRC-16/CCITT-FALSE over `[b0 b1 b2 b3 b5 b6 b7 b8 00]` + data, ring→phone = CRC-16/MODBUS.
 */
internal object RingWire {
    const val HEADER = 12

    class Request(val module: Int, val seq: Int, val status: Int, val command: Int, val sub: Int, val data: ByteArray)

    fun batchOf(frame: ByteArray): Long {
        var crc = 0L
        for (b in frame) {
            crc = crc xor ((b.toLong() and 0xFF) shl 24)
            repeat(8) { crc = (if (crc and 0x80000000L != 0L) (crc shl 1) xor 0x1EDC6F41L else crc shl 1) and 0xFFFFFFFFL }
        }
        return crc
    }

    /** Null unless [frame] is a well-formed phone→ring request with the right checksum. */
    fun request(frame: ByteArray): Request? {
        if (frame.size < HEADER || u8(frame, 0) != 0x64 || u8(frame, 2) != 0x64) return null
        if (u16(frame, 8) != frame.size) return null
        val compact = byteArrayOf(frame[0], frame[1], frame[2], frame[3], frame[5], frame[6], frame[7], frame[8], 0)
        val crc = ccitt(frame.copyOfRange(HEADER, frame.size), ccitt(compact, 0xFFFF))
        if (crc != u16(frame, 10)) return null
        return Request(u8(frame, 1), u16(frame, 3), u8(frame, 5), u8(frame, 6), u8(frame, 7), frame.copyOfRange(HEADER, frame.size))
    }

    /** A ring→phone frame, split into fragments of at most [chunk] payload bytes, highest index first. */
    fun answer(module: Int, seq: Int, status: Int, command: Int, sub: Int, data: ByteArray, chunk: Int): List<ByteArray> {
        val f = ByteArray(HEADER + data.size)
        f[0] = 0x64
        f[1] = module.toByte()
        f[2] = 0x64
        put16(f, 3, seq)
        f[5] = status.toByte()
        f[6] = command.toByte()
        f[7] = sub.toByte()
        put16(f, 8, f.size)
        data.copyInto(f, HEADER)
        put16(f, 10, modbus(f))
        val batch = batchOf(f)
        val n = maxOf(1, (f.size + chunk - 1) / chunk)
        return List(n) { i ->
            val part = f.copyOfRange(i * chunk, minOf((i + 1) * chunk, f.size))
            byteArrayOf((n - 1 - i).toByte()) + ByteArray(4) { b -> (batch ushr (8 * b)).toByte() } + part
        }
    }

    /** The 6-byte transport error the ring sends for a bad batch id (§3.1; its content is not modelled). */
    fun transportError(): ByteArray = ByteArray(6)

    private fun ccitt(data: ByteArray, init: Int): Int {
        var crc = init
        for (b in data) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) { crc = (if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1) and 0xFFFF }
        }
        return crc
    }

    private fun modbus(data: ByteArray): Int {
        var crc = 0xFFFF
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
        }
        return crc
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun u16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun put16(b: ByteArray, i: Int, v: Int) {
        b[i] = v.toByte()
        b[i + 1] = (v ushr 8).toByte()
    }
}
