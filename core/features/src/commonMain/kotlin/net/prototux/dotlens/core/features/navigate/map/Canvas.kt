package net.prototux.nothingeven.core.features.navigate.map

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/** Thick lines and discs on an 8-bit gray buffer; points off the canvas are clipped. */
internal class Canvas(private val width: Int, private val height: Int, private val luma: IntArray) {
    fun disc(cx: Double, cy: Double, radius: Double, gray: Int) {
        val r2 = radius * radius
        for (y in floor(cy - radius).toInt()..ceil(cy + radius).toInt()) {
            if (y !in 0 until height) continue
            for (x in floor(cx - radius).toInt()..ceil(cx + radius).toInt()) {
                if (x !in 0 until width) continue
                val dx = x + 0.5 - cx
                val dy = y + 0.5 - cy
                if (dx * dx + dy * dy <= r2) luma[y * width + x] = gray
            }
        }
    }

    /** Discs stamped every half radius along each segment, clipped to the canvas first. */
    fun polyline(points: List<Pair<Double, Double>>, radius: Double, gray: Int) {
        for (i in 0 until points.size - 1) {
            val (x0, y0, x1, y1) = clip(points[i], points[i + 1], radius) ?: continue
            val len = hypot(x1 - x0, y1 - y0)
            val steps = (len / (radius / 2)).toInt().coerceIn(1, MAX_STAMPS)
            for (s in 0..steps) {
                val t = s.toDouble() / steps
                disc(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, radius, gray)
            }
        }
    }

    /** Liang-Barsky against the canvas grown by [margin]; null when the segment misses it. */
    private fun clip(a: Pair<Double, Double>, b: Pair<Double, Double>, margin: Double): List<Double>? {
        val (x0, y0) = a
        val dx = b.first - x0
        val dy = b.second - y0
        var t0 = 0.0
        var t1 = 1.0
        val edges = listOf(-dx to x0 + margin, dx to width + margin - x0, -dy to y0 + margin, dy to height + margin - y0)
        for ((p, q) in edges) {
            if (p == 0.0) {
                if (q < 0) return null
                continue
            }
            val t = q / p
            if (p < 0) t0 = maxOf(t0, t) else t1 = minOf(t1, t)
            if (t0 > t1) return null
        }
        return listOf(x0 + t0 * dx, y0 + t0 * dy, x0 + t1 * dx, y0 + t1 * dy)
    }

    private companion object {
        /** A clipped segment needs far fewer; this bounds a degenerate radius. */
        const val MAX_STAMPS = 4096
    }
}
