package net.prototux.nothingeven.device.g2.frame

/**
 * Reads top-level varint fields of a protobuf payload without a schema.
 *
 * Every G2 `*DataPackage` starts with field 1 = command and field 2 = msgId (`PROTOCOL_NATIVE.md` §0.2).
 * The driver needs both before (and independently of) a full decode: to match replies, to feed acks to the
 * link engine and to log frames whose schema is unknown or wrong.
 */
object ProtoPeek {
    class Head(val command: Int?, val msgId: Int?)

    /** Null when [payload] is not well-formed protobuf at the top level. */
    fun head(payload: ByteArray): Head? {
        val fields = topLevelVarints(payload) ?: return null
        return Head(fields[1]?.toInt(), fields[2]?.toInt())
    }

    /**
     * First value of each top-level varint field; null on malformed input. Unlike a proto3 decode this keeps
     * presence: a field the glasses did not send is absent, not 0.
     */
    fun topLevelVarints(payload: ByteArray): Map<Int, Long>? {
        val out = HashMap<Int, Long>()
        return if (scan(payload, onVarint = { f, v -> if (f !in out) out[f] = v })) out else null
    }

    /** Content of the first top-level length-delimited [field] (sub-message, string, bytes), or null. */
    fun lengthDelimited(payload: ByteArray, field: Int): ByteArray? {
        var found: ByteArray? = null
        val ok = scan(payload, onLen = { f, from, to -> if (f == field && found == null) found = payload.copyOfRange(from, to) })
        return if (ok) found else null
    }

    private fun scan(
        payload: ByteArray,
        onVarint: (field: Int, value: Long) -> Unit = { _, _ -> },
        onLen: (field: Int, from: Int, to: Int) -> Unit = { _, _, _ -> },
    ): Boolean {
        var pos = 0
        while (pos < payload.size) {
            val (tag, afterTag) = readVarint(payload, pos) ?: return false
            pos = afterTag
            val field = (tag ushr 3).toInt()
            if (field == 0) return false
            when ((tag and 7).toInt()) {
                WIRE_VARINT -> {
                    val (v, next) = readVarint(payload, pos) ?: return false
                    onVarint(field, v)
                    pos = next
                }
                WIRE_I64 -> pos += 8
                WIRE_LEN -> {
                    val (n, next) = readVarint(payload, pos) ?: return false
                    if (n < 0 || n > payload.size - next) return false
                    onLen(field, next, next + n.toInt())
                    pos = next + n.toInt()
                }
                WIRE_I32 -> pos += 4
                else -> return false
            }
            if (pos > payload.size) return false
        }
        return true
    }

    /** (value, position after it), or null when truncated or longer than 10 bytes. */
    fun readVarint(buf: ByteArray, start: Int): Pair<Long, Int>? {
        var result = 0L
        var shift = 0
        var pos = start
        while (pos < buf.size && shift < 70) {
            val b = buf[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result to pos
            shift += 7
        }
        return null
    }

    private const val WIRE_VARINT = 0
    private const val WIRE_I64 = 1
    private const val WIRE_LEN = 2
    private const val WIRE_I32 = 5
}
