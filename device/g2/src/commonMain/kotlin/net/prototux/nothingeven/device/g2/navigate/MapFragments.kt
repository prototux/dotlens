package net.prototux.nothingeven.device.g2.navigate

import net.prototux.nothingeven.core.device.navigate.MapSize

/** One piece of a map BMP as it goes on the wire. */
class MapFragment(val session: Int, val index: Int, val totalSize: Int, val bytes: ByteArray) {
    override fun toString(): String = "MapFragment(session=$session, $index, ${bytes.size}/$totalSize B)"
}

/**
 * Map sizes and fragmenting (`PROTOCOL_NATIVE.md` §7, DECODED `apollo-decomp-10.c:10835-10990`): the mini map
 * decompresses into an 18 000 B buffer with about 8 KiB of raw data per message; the overview map reassembles up
 * to 60 000 B from fragments of about 4 KiB, each acked by an echo. The dimensions are not decoded (the firmware
 * has a "Display size mismatch" check), so [MINI] and [OVERVIEW] are our guesses that fit those buffers.
 * Unverified on hardware; capture C12 (a Navigate map push) settles them.
 */
object MapFragments {
    val MINI = MapSize(120, 120)
    val OVERVIEW = MapSize(400, 240)

    const val MINI_BUFFER_BYTES = 18_000
    const val OVERVIEW_BUFFER_BYTES = 60_000

    /** Per message; [MINI] as a BMP (7 318 B) fits one, so 2.3.2 firmware, which has no fragment fields, gets it whole. */
    const val MINI_FRAGMENT_BYTES = 8 * 1024
    const val OVERVIEW_FRAGMENT_BYTES = 4 * 1024

    init {
        check(Bmp4.size(MINI.width, MINI.height) <= MINI_FRAGMENT_BYTES)
        check(Bmp4.size(OVERVIEW.width, OVERVIEW.height) <= OVERVIEW_BUFFER_BYTES)
    }

    fun split(bmp: ByteArray, session: Int, fragmentBytes: Int): List<MapFragment> {
        require(bmp.isNotEmpty()) { "empty map" }
        return (bmp.indices step fragmentBytes).mapIndexed { i, from ->
            MapFragment(session, i, bmp.size, bmp.copyOfRange(from, minOf(bmp.size, from + fragmentBytes)))
        }
    }
}
