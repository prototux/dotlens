package net.prototux.nothingeven.device.g2.frame

sealed interface Reassembly {
    /** A fragment was stored; more are needed. */
    data object Pending : Reassembly

    data class Complete(val message: AaMessage) : Reassembly

    /** Bytes that do not form a usable message. Reported, never dropped silently (g2cc fix 8). */
    class Corrupt(val reason: String, val raw: ByteArray) : Reassembly {
        override fun toString(): String = "Corrupt($reason, ${raw.size} B)"
    }
}

/**
 * Collects AA packets from one notify characteristic of one lens into [AaMessage]s (fix 8). Fragments of one
 * message share seq and service id (`G2_BLE_PROTOCOL.md` §2.1). Not thread-safe: one instance per stream.
 * Ported from evenapp v1 `protocol/Frame.kt` (Reassembler), with corrupt input reported instead of dropped.
 */
class Reassembler(private val maxPending: Int = DEFAULT_MAX_PENDING) {
    private val pending = LinkedHashMap<Key, Array<ByteArray?>>()

    /** Partial messages evicted because more than [maxPending] were open at once. */
    var evicted: Int = 0
        private set

    fun feed(packet: ByteArray): Reassembly {
        if (packet.size < AaFrame.HEADER_LEN || packet.u8(0) != AaFrame.MAGIC) {
            return Reassembly.Corrupt("not an AA packet", packet)
        }
        val len = packet.u8(3)
        val total = maxOf(packet.u8(4), 1)
        val serial = packet.u8(5)
        val body = packet.copyOfRange(AaFrame.HEADER_LEN, packet.size)
        if (len > body.size) return Reassembly.Corrupt("length $len exceeds ${body.size} B body", packet)
        if (total == 1) return finish(packet, listOf(body.copyOfRange(0, len)))
        if (serial !in 1..total) return Reassembly.Corrupt("packet $serial of $total", packet)

        val key = Key(packet.u8(1), packet.u8(2), packet.u8(6))
        if (serial == 1) pending.remove(key)
        val parts = pending.getOrPut(key) { arrayOfNulls(total) }
        if (parts.size != total) {
            pending.remove(key)
            return Reassembly.Corrupt("packet total changed mid-message", packet)
        }
        parts[serial - 1] = body.copyOfRange(0, len)
        evictOverflow()
        if (serial < total) return Reassembly.Pending
        pending.remove(key)
        val missing = parts.indices.filter { parts[it] == null }.map { it + 1 }
        if (missing.isNotEmpty()) return Reassembly.Corrupt("missing packets $missing of $total", packet)
        return finish(packet, parts.map { it!! })
    }

    /** [parts] are the packet bodies; the last one ends with the CRC of the whole payload. */
    private fun finish(header: ByteArray, parts: List<ByteArray>): Reassembly {
        val last = parts.last()
        if (last.size < AaFrame.CRC_LEN) return Reassembly.Corrupt("final packet has no CRC", header)
        val payload = concat(parts.dropLast(1) + listOf(last.copyOfRange(0, last.size - AaFrame.CRC_LEN)))
        val crc = (last[last.size - 2].toInt() and 0xFF) or ((last[last.size - 1].toInt() and 0xFF) shl 8)
        val message = AaMessage(header.u8(1), header.u8(2), header.u8(6), header.u8(7), payload)
        if (Crc.crc16Ccitt(payload) != crc) return Reassembly.Corrupt("CRC mismatch on $message", payload)
        return Reassembly.Complete(message)
    }

    private fun evictOverflow() {
        while (pending.size > maxPending) {
            pending.remove(pending.keys.first())
            evicted++
        }
    }

    private data class Key(val type: Int, val seq: Int, val sid: Int)

    companion object {
        /** The glasses interleave few multi-packet replies; more open at once means lost fragments. */
        const val DEFAULT_MAX_PENDING = 8
    }
}

internal fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF

internal fun concat(parts: List<ByteArray>): ByteArray {
    val out = ByteArray(parts.sumOf { it.size })
    var at = 0
    for (p in parts) {
        p.copyInto(out, at)
        at += p.size
    }
    return out
}
