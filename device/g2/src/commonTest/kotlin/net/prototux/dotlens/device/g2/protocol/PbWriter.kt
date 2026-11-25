package net.prototux.nothingeven.device.g2.protocol

/**
 * A minimal protobuf writer for tests: builds replies and raw varints independently of the Wire classes.
 * Fields are written in call order. Ported from evenapp v1 `protocol/Proto.kt` (Msg).
 */
internal class PbWriter {
    private val out = ArrayList<Byte>()

    fun varint(field: Int, value: Long): PbWriter = apply {
        tag(field, WIRE_VARINT)
        raw(value)
    }

    fun varint(field: Int, value: Int): PbWriter = varint(field, value.toLong())

    fun bytes(field: Int, value: ByteArray): PbWriter = apply {
        tag(field, WIRE_LEN)
        raw(value.size.toLong())
        value.forEach { out.add(it) }
    }

    fun message(field: Int, value: PbWriter): PbWriter = bytes(field, value.encode())

    fun encode(): ByteArray = out.toByteArray()

    private fun tag(field: Int, wire: Int) = raw(((field shl 3) or wire).toLong())

    /** Unsigned varint; negative values use 64-bit two's complement, like protobuf int32/int64. */
    private fun raw(value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) {
            out.add(((v and 0x7F) or 0x80).toByte())
            v = v ushr 7
        }
        out.add(v.toByte())
    }

    private companion object {
        const val WIRE_VARINT = 0
        const val WIRE_LEN = 2
    }
}
