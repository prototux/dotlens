package net.prototux.nothingeven.device.g2.ring

import net.prototux.nothingeven.device.g2.frame.Crc
import net.prototux.nothingeven.device.g2.frame.u8

/**
 * The R1 ring's inner frame on its own GATT link (not AA-framed):
 * `[0]=0x64 [1]=module [2]=0x64 [3..4]=seq u16 LE [5]=status [6]=command [7]=sub
 * [8..9]=total length u16 LE [10..11]=CRC-16 u16 LE [12..]=data`.
 *
 * The checksum differs by direction (openCFW `r1/docs/protocol.md` §4, MIT): phone→ring ([encode]) is
 * CRC-16/CCITT-FALSE over the compact preimage `[b0 b1 b2 b3 b5 b6 b7 b8 00]` then the data ("Strong", 11 TX
 * models of the first-party app); ring→phone ([parse], [encodeFromRing]) is CRC-16/MODBUS over the whole frame
 * with bytes 10-11 zeroed ("Proven"). [encode] reproduces the official app's captured requests byte for byte
 * (`testdata/vectors/ring_and_file.json`, from g2-kit-unofficial, MIT). Layout ported from evenapp v1
 * `ring_frame.py`, whose phone→ring checksum was wrong (hardware test 1: pairAuth never answered).
 */
class RingFrame(
    val module: Int,
    val command: Int,
    val sub: Int = 0,
    val status: Int = STATUS_REQUEST,
    val seq: Int = 0,
    val data: ByteArray = ByteArray(0),
) {
    init {
        require(seq in 0..0xFFFF) { "seq is u16, was $seq" }
        require(HEADER_LEN + data.size <= 0xFFFF) { "frame too long" }
    }

    /** A phone→ring request. */
    fun encode(): ByteArray {
        val out = layout()
        out.putU16(10, phoneChecksum(out))
        return out
    }

    /** A ring→phone frame (the simulator's answers and tests). */
    fun encodeFromRing(): ByteArray {
        val out = layout()
        out.putU16(10, Crc.crc16Modbus(out))
        return out
    }

    private fun layout(): ByteArray {
        val out = ByteArray(HEADER_LEN + data.size)
        out[0] = MARKER.toByte()
        out[1] = module.toByte()
        out[2] = MARKER.toByte()
        out.putU16(3, seq)
        out[5] = status.toByte()
        out[6] = command.toByte()
        out[7] = sub.toByte()
        out.putU16(8, out.size)
        data.copyInto(out, HEADER_LEN)
        return out
    }

    override fun equals(other: Any?): Boolean =
        other is RingFrame && other.module == module && other.command == command && other.sub == sub &&
            other.status == status && other.seq == seq && other.data.contentEquals(data)

    override fun hashCode(): Int = ((module * 31 + command) * 31 + seq) * 31 + data.contentHashCode()

    override fun toString(): String = "RingFrame(module=$module, cmd=$command, sub=$sub, status=$status, seq=$seq, ${data.size} B)"

    sealed interface Parsed {
        /** [crcOk] false is reported, not hidden: the caller logs it (`RING.md`). */
        data class Frame(val frame: RingFrame, val declaredLength: Int, val crcOk: Boolean) : Parsed
        data class NotRing(val reason: String) : Parsed
    }

    companion object {
        const val MARKER = 0x64
        const val HEADER_LEN = 12

        const val MODULE_SYSTEM = 1
        const val MODULE_HEALTH = 2
        const val MODULE_SPORT = 3

        const val STATUS_REQUEST = 0
        const val STATUS_SET = 1
        const val STATUS_PUSH = 2
        const val STATUS_ACK = 3

        /**
         * System module requests are command 0 with the function as sub (openCFW protocol.md §5.1, keys
         * `command<<8|sub`; the captured pairAuth is `.. 00 08 ..`). Only read-only functions and pairAuth are
         * used; everything mutating is deliberately absent. Health requests are module [MODULE_HEALTH],
         * command = metric, sub [RingHealth.HEALTH_SUB_DAILY].
         */
        const val CMD_SYSTEM = 0x00
        const val SUB_DEVICE_STATUS = 0x01
        const val SUB_DEVICE_INFO = 0x02
        const val SUB_SYSTEM_TIME = 0x05
        const val SUB_PAIR_AUTH = 0x08

        /** pairAuth's data: 1 selects the phone role and triggers link security (openCFW §5.1, "Proven (physical)"). */
        const val PAIR_AUTH_PHONE_ROLE = 0x01

        fun system(sub: Int, seq: Int, data: ByteArray = ByteArray(0)) =
            RingFrame(MODULE_SYSTEM, CMD_SYSTEM, sub, seq = seq, data = data)

        fun pairAuth(seq: Int) = system(SUB_PAIR_AUTH, seq, byteArrayOf(PAIR_AUTH_PHONE_ROLE.toByte()))

        /** CRC-16/CCITT-FALSE over `[b0 b1 b2 b3 b5 b6 b7 b8 00]`, then over the data. */
        internal fun phoneChecksum(frame: ByteArray): Int {
            val compact = byteArrayOf(frame[0], frame[1], frame[2], frame[3], frame[5], frame[6], frame[7], frame[8], 0)
            return Crc.crc16Ccitt(frame.copyOfRange(HEADER_LEN, frame.size), init = Crc.crc16Ccitt(compact))
        }

        /** Whether [bytes] carries a valid phone→ring checksum (the simulator's and the tests' check). */
        fun requestChecksumOk(bytes: ByteArray): Boolean =
            bytes.size >= HEADER_LEN && phoneChecksum(bytes) == bytes.u16(10)

        fun parse(bytes: ByteArray): Parsed {
            if (bytes.size < HEADER_LEN || bytes.u8(0) != MARKER || bytes.u8(2) != MARKER) {
                return Parsed.NotRing("no 0x64 markers in ${bytes.size} B")
            }
            val zeroed = bytes.copyOf().also { it[10] = 0; it[11] = 0 }
            val frame = RingFrame(
                module = bytes.u8(1),
                command = bytes.u8(6),
                sub = bytes.u8(7),
                status = bytes.u8(5),
                seq = bytes.u16(3),
                data = bytes.copyOfRange(HEADER_LEN, bytes.size),
            )
            return Parsed.Frame(frame, bytes.u16(8), Crc.crc16Modbus(zeroed) == bytes.u16(10))
        }
    }
}

internal fun ByteArray.u16(i: Int): Int = u8(i) or (u8(i + 1) shl 8)

internal fun ByteArray.putU16(i: Int, v: Int) {
    this[i] = (v and 0xFF).toByte()
    this[i + 1] = ((v ushr 8) and 0xFF).toByte()
}
