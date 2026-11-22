package net.prototux.nothingeven.core.sim

/**
 * Minimal protobuf reading and writing for envelopes and replies that have no message in `proto/g2`
 * (dev_settings auth types, `81`/`20`/`30`/`91` init services). Typed services use the Wire classes.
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
        value.forEach { out += it }
    }

    fun msg(field: Int, inner: PbWriter): PbWriter = bytes(field, inner.toByteArray())

    fun string(field: Int, value: String): PbWriter = bytes(field, value.encodeToByteArray())

    /** A protobuf `float` (fixed32, little-endian). */
    fun float(field: Int, value: Float): PbWriter = apply {
        tag(field, WIRE_FIXED32)
        val bits = value.toRawBits()
        repeat(4) { out += (bits ushr (8 * it)).toByte() }
    }

    /** A protobuf `double` (fixed64, little-endian): what the firmware rejects where it wants a float. */
    fun double(field: Int, value: Double): PbWriter = apply {
        tag(field, WIRE_FIXED64)
        val bits = value.toRawBits()
        repeat(8) { out += (bits ushr (8 * it)).toByte() }
    }

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun tag(field: Int, wireType: Int) = raw(((field shl 3) or wireType).toLong())

    /** Negative values take ten bytes (two's complement), as protobuf int32/int64 do. */
    private fun raw(value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) {
            out += ((v and 0x7F) or 0x80).toByte()
            v = v ushr 7
        }
        out += v.toByte()
    }
}

internal class PbField(val number: Int, val wireType: Int, val varint: Long, val bytes: ByteArray?)

internal object PbReader {
    /** Top-level fields of [data], or null when it is not well-formed protobuf. */
    fun read(data: ByteArray): List<PbField>? {
        val fields = mutableListOf<PbField>()
        var pos = 0
        fun varint(): Long? {
            var result = 0L
            var shift = 0
            while (pos < data.size && shift < 64) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            return null
        }
        while (pos < data.size) {
            val tag = varint() ?: return null
            val number = (tag ushr 3).toInt()
            if (number == 0) return null
            when (val type = (tag and 7).toInt()) {
                WIRE_VARINT -> fields += PbField(number, type, varint() ?: return null, null)
                WIRE_LEN -> {
                    val len = varint()?.takeIf { it >= 0 && pos + it <= data.size }?.toInt() ?: return null
                    fields += PbField(number, type, 0, data.copyOfRange(pos, pos + len))
                    pos += len
                }
                WIRE_FIXED64, WIRE_FIXED32 -> {
                    val len = if (type == WIRE_FIXED64) 8 else 4
                    if (pos + len > data.size) return null
                    fields += PbField(number, type, 0, data.copyOfRange(pos, pos + len))
                    pos += len
                }
                else -> return null
            }
        }
        return fields
    }
}

internal fun List<PbField>.varint(number: Int): Long? = lastOrNull { it.number == number && it.wireType == WIRE_VARINT }?.varint

internal fun List<PbField>.bytes(number: Int): ByteArray? = lastOrNull { it.number == number && it.wireType == WIRE_LEN }?.bytes

internal fun List<PbField>.int(number: Int): Int? = varint(number)?.toInt()

internal fun List<PbField>.string(number: Int): String? = bytes(number)?.decodeToString()

internal fun List<PbField>.message(number: Int): List<PbField>? = bytes(number)?.let(PbReader::read)

/** Every occurrence of a repeated message field, in wire order. */
internal fun List<PbField>.messages(number: Int): List<List<PbField>> =
    filter { it.number == number && it.wireType == WIRE_LEN }.mapNotNull { f -> f.bytes?.let(PbReader::read) }

internal fun List<PbField>.strings(number: Int): List<String> =
    filter { it.number == number && it.wireType == WIRE_LEN }.mapNotNull { it.bytes?.decodeToString() }

internal fun List<PbField>.has(number: Int): Boolean = any { it.number == number }

/** A `float` field; null when absent or not encoded as fixed32 (e.g. sent as a double). */
internal fun List<PbField>.float(number: Int): Float? =
    lastOrNull { it.number == number && it.wireType == WIRE_FIXED32 }?.bytes?.let { floatAt(it, 0) }

/**
 * A `repeated float` field, packed (one length-delimited run, the proto3 default) or not; null when a packed run
 * is not a whole number of floats.
 */
internal fun List<PbField>.floats(number: Int): List<Float>? = buildList {
    for (f in this@floats) {
        if (f.number != number) continue
        val b = f.bytes ?: continue
        when (f.wireType) {
            WIRE_FIXED32 -> add(floatAt(b, 0))
            WIRE_LEN -> {
                if (b.size % 4 != 0) return null
                for (pos in b.indices step 4) add(floatAt(b, pos))
            }
        }
    }
}

/** True when field [number] is present with a wire type other than [wireType]. */
internal fun List<PbField>.hasOtherWireType(number: Int, wireType: Int): Boolean = any { it.number == number && it.wireType != wireType }

private fun floatAt(b: ByteArray, pos: Int): Float =
    Float.fromBits((0 until 4).fold(0) { acc, i -> acc or ((b[pos + i].toInt() and 0xFF) shl (8 * i)) })

private const val WIRE_VARINT = 0
private const val WIRE_FIXED64 = 1
private const val WIRE_LEN = 2
internal const val WIRE_FIXED32 = 5
