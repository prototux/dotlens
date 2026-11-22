package net.prototux.nothingeven.core.features.terminal

/**
 * The glasses number sessions with 32-bit ids, even-terminal with UUIDs: each server id gets the next small
 * number the first time it is seen and keeps it for as long as the feature runs.
 */
internal class SessionIds {
    private val byServer = mutableMapOf<String, Int>()
    private val byGlasses = mutableMapOf<Int, String>()

    fun glasses(serverId: String): Int = byServer.getOrPut(serverId) {
        (byServer.size + 1).also { byGlasses[it] = serverId }
    }

    fun server(glassesId: Int): String? = byGlasses[glassesId]
}

/** How many UTF-8 bytes [s] takes. */
internal fun utf8Size(s: String): Int = s.encodeToByteArray().size

/**
 * The longest prefix of [s] (in chars) that fits in [maxBytes] of UTF-8 without splitting a code point; at least one
 * code point when [maxBytes] holds one.
 */
internal fun utf8Prefix(s: String, maxBytes: Int): Int {
    var bytes = 0
    var i = 0
    while (i < s.length) {
        val c = s[i]
        val pair = c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()
        val size = when {
            pair -> 4
            c.code < 0x80 -> 1
            c.code < 0x800 -> 2
            else -> 3
        }
        if (bytes + size > maxBytes) break
        bytes += size
        i += if (pair) 2 else 1
    }
    return i
}
