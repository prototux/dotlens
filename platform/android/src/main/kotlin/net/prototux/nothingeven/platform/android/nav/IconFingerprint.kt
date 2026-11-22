package net.prototux.nothingeven.platform.android.nav

import net.prototux.nothingeven.core.device.navigate.TurnSign

/**
 * A 64-bit average hash of an icon's shape: the "ink" (alpha, or contrast against the corner pixel for an opaque
 * icon) averaged over an 8x8 grid, one bit per cell above the mean, row-major from the top-left, MSB first.
 * Tint and size do not change it, so a notification's large icon matches the app's drawable.
 */
object IconFingerprint {
    fun of(width: Int, height: Int, argb: IntArray): Long {
        require(width > 0 && height > 0 && argb.size == width * height) { "${argb.size} pixels for ${width}x$height" }
        val useAlpha = argb.any { (it ushr 24) < OPAQUE_ENOUGH }
        val corner = luma(argb[0])
        val sums = LongArray(CELLS)
        val counts = IntArray(CELLS)
        for (y in 0 until height) {
            val cy = y * GRID / height
            for (x in 0 until width) {
                val p = argb[y * width + x]
                val ink = if (useAlpha) p ushr 24 else kotlin.math.abs(luma(p) - corner)
                val cell = cy * GRID + x * GRID / width
                sums[cell] += ink.toLong()
                counts[cell]++
            }
        }
        val averages = DoubleArray(CELLS) { if (counts[it] == 0) 0.0 else sums[it].toDouble() / counts[it] }
        val mean = averages.average()
        var bits = 0L
        for (a in averages) bits = (bits shl 1) or if (a > mean) 1L else 0L
        return bits
    }

    fun distance(a: Long, b: Long): Int = (a xor b).countOneBits()

    private fun luma(p: Int): Int = (299 * ((p shr 16) and 0xFF) + 587 * ((p shr 8) and 0xFF) + 114 * (p and 0xFF)) / 1000

    private const val GRID = 8
    private const val CELLS = GRID * GRID
    private const val OPAQUE_ENOUGH = 128
}

/**
 * CoMaps' turn icons (`CarDirection.getTurnRes()`, android/sdk/src/main/java/app/organicmaps/sdk/routing/
 * CarDirection.java) by [IconFingerprint], computed from the `.webp` files of CoMaps' own `drawable-xxhdpi` (identical at
 * xhdpi and when scaled to 48 or 64 px; the closest two icons differ in 11 bits). A fingerprint more than
 * [MAX_DISTANCE] bits from all of them, or none, is straight ahead (D28: unknown -> straight).
 * Unverified on hardware: the notification's large icon as the listener receives it.
 */
object CoMapsIcons {
    const val MAX_DISTANCE = 5

    private val TABLE: Map<Long, TurnSign> = mapOf(
        0x18183c1818181818UL.toLong() to TurnSign.Straight, // ic_turn_straight (also NO_TURN)
        0x081e3e2820202020UL.toLong() to TurnSign.Right, // ic_turn_right
        0x387e6e6660606060UL.toLong() to TurnSign.SharpRight, // ic_turn_right_sharp
        0x0e1c1c3030303030UL.toLong() to TurnSign.SlightRight, // ic_turn_right_slight
        0x10787c1404040404UL.toLong() to TurnSign.Left, // ic_turn_left
        0x1c7e766606060606UL.toLong() to TurnSign.SharpLeft, // ic_turn_left_sharp
        0x7038380c0c0c0c0cUL.toLong() to TurnSign.SlightLeft, // ic_turn_left_slight
        0x183c362626763606UL.toLong() to TurnSign.UTurnCcw, // ic_turn_uleft
        0x183c6c64646e6c60UL.toLong() to TurnSign.UTurnCw, // ic_turn_uright
        0x183c66c3c3663c18UL.toLong() to TurnSign.RoundaboutCcw, // ic_turn_round (enter, leave, stay)
        0xf8fafeef8f80c000UL.toLong() to TurnSign.Straight, // ic_turn_finish
        0x00e0707c1c0e0e0eUL.toLong() to TurnSign.ForkLeft, // ic_exit_highway_to_left
        0x00070e3e38707070UL.toLong() to TurnSign.ForkRight, // ic_exit_highway_to_right
    )

    /** The finish flag's fingerprint: the last maneuver. */
    val FINISH: Long = 0xf8fafeef8f80c000UL.toLong()

    fun sign(fingerprint: Long?): TurnSign = nearest(fingerprint)?.let { TABLE.getValue(it) } ?: TurnSign.Straight

    fun isFinish(fingerprint: Long?): Boolean = nearest(fingerprint) == FINISH

    private fun nearest(fingerprint: Long?): Long? {
        fingerprint ?: return null
        val best = TABLE.keys.minBy { IconFingerprint.distance(it, fingerprint) }
        return best.takeIf { IconFingerprint.distance(it, fingerprint) <= MAX_DISTANCE }
    }
}
