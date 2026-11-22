package net.prototux.nothingeven.device.g2.ring

import net.prototux.nothingeven.device.g2.frame.Crc
import net.prototux.nothingeven.device.g2.frame.concat
import net.prototux.nothingeven.device.g2.frame.u8

/**
 * Ring transport fragments (`RING.md` Framing): `[0]=index u8 [1..4]=batch id u32 LE [5..]=payload`.
 * The batch id is the canonical CRC-32C of the reassembled inner frame; fragments are concatenated in
 * DESCENDING index order, so the first fragment sent carries the highest index.
 */
object RingFragments {
    const val HEADER_LEN = 5

    /** v1 default fragment payload; the ring's real limit is unverified on hardware. */
    const val DEFAULT_CHUNK = 20

    fun split(frame: ByteArray, chunk: Int = DEFAULT_CHUNK): List<ByteArray> {
        require(chunk >= 1) { "chunk must be positive" }
        val batch = Crc.crc32c(frame)
        val count = maxOf(1, (frame.size + chunk - 1) / chunk)
        require(count <= 0x100) { "frame needs more than 256 fragments" }
        return List(count) { i ->
            val part = frame.copyOfRange(i * chunk, minOf((i + 1) * chunk, frame.size))
            val out = ByteArray(HEADER_LEN + part.size)
            out[0] = (count - 1 - i).toByte()
            for (b in 0..3) out[1 + b] = ((batch ushr (8 * b)) and 0xFF).toByte()
            part.copyInto(out, HEADER_LEN)
            out
        }
    }
}

sealed interface RingAssembly {
    data object Pending : RingAssembly

    /** [batchOk] false: the batch id is not the CRC-32C of [frame] (reported, not hidden). */
    class Complete(val frame: ByteArray, val batchOk: Boolean) : RingAssembly

    data class Corrupt(val reason: String) : RingAssembly
}

/** Collects ring fragments per batch id into inner frames. Ported from evenapp v1 `ring_frame.py` (Assembler). */
class RingAssembler(private val maxPending: Int = 8) {
    private val batches = LinkedHashMap<Long, MutableMap<Int, ByteArray>>()

    fun feed(fragment: ByteArray): RingAssembly {
        if (fragment.size < RingFragments.HEADER_LEN) return RingAssembly.Corrupt("fragment of ${fragment.size} B")
        val index = fragment.u8(0)
        var batch = 0L
        for (b in 0..3) batch = batch or (fragment.u8(1 + b).toLong() shl (8 * b))
        val parts = batches.getOrPut(batch) { HashMap() }
        parts[index] = fragment.copyOfRange(RingFragments.HEADER_LEN, fragment.size)
        while (batches.size > maxPending) batches.remove(batches.keys.first())

        val blob = concat(parts.keys.sortedDescending().map { parts.getValue(it) })
        if (blob.size < RingFrame.HEADER_LEN) return RingAssembly.Pending
        val need = blob.u16(8)
        if (need < RingFrame.HEADER_LEN) {
            batches.remove(batch)
            return RingAssembly.Corrupt("declared length $need is shorter than the header")
        }
        if (blob.size < need) return RingAssembly.Pending
        batches.remove(batch)
        val frame = blob.copyOfRange(0, need)
        return RingAssembly.Complete(frame, Crc.crc32c(frame) == batch)
    }
}
