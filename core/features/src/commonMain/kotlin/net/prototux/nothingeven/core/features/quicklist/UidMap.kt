package net.prototux.nothingeven.core.features.quicklist

import net.prototux.nothingeven.core.providers.tasks.TaskRecord

/**
 * The glasses' row ids (`QuicklistItem.uid`, uint32, nonzero) for back-end tasks: a hash of the back-end id, so a
 * task keeps its uid across pushes and restarts (v1 derived it from a CRC of the text). Collisions take the next
 * free value, in id order so the outcome does not depend on the list order.
 */
internal object UidMap {
    fun assign(tasks: List<TaskRecord>): Map<Int, TaskRecord> {
        val out = LinkedHashMap<Int, TaskRecord>()
        for (task in tasks.sortedBy { it.id }) {
            var uid = hash(task.id)
            while (uid in out) uid = if (uid == Int.MAX_VALUE) 1 else uid + 1
            out[uid] = task
        }
        return out
    }

    /** FNV-1a 32 over the UTF-8 id, kept positive and nonzero (the firmware's uid 0 is "none"). */
    fun hash(id: String): Int {
        var h = 0x811C9DC5.toInt()
        for (b in id.encodeToByteArray()) h = (h xor (b.toInt() and 0xFF)) * 0x01000193
        return (h and Int.MAX_VALUE).takeIf { it != 0 } ?: 1
    }
}
