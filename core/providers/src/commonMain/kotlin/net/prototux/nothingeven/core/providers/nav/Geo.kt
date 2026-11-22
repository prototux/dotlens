package net.prototux.nothingeven.core.providers.nav

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double) {
    init {
        require(lat in -90.0..90.0 && lon in -180.0..180.0) { "not a position: $lat,$lon" }
    }

    override fun toString(): String = "$lat,$lon"

    companion object {
        /** Also the exponent form Kotlin writes for tiny values (`1.0E-5`), as `lat,lon` entries are saved from doubles. */
        private val PAIR = Regex("""^\s*(-?\d+(?:\.\d+)?(?:[eE]-?\d+)?)\s*,\s*(-?\d+(?:\.\d+)?(?:[eE]-?\d+)?)\s*$""")

        /** `"48.85,2.35"` (what the user may type instead of an address); null for anything else. */
        fun parse(s: String): LatLon? {
            val m = PAIR.matchEntire(s) ?: return null
            val lat = m.groupValues[1].toDouble()
            val lon = m.groupValues[2].toDouble()
            return if (lat in -90.0..90.0 && lon in -180.0..180.0) LatLon(lat, lon) else null
        }
    }
}

/** Spherical-earth geometry, good to well under a metre at street scale. Ported from evenapp v1 `backends/routing.py`. */
object Geo {
    const val EARTH_RADIUS_M = 6_371_000.0

    fun distance(a: LatLon, b: LatLon): Double {
        val lat1 = rad(a.lat)
        val lat2 = rad(b.lat)
        val h = sin((lat2 - lat1) / 2).let { it * it } + cos(lat1) * cos(lat2) * sin(rad(b.lon - a.lon) / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Initial bearing from [a] to [b], degrees clockwise from north, 0 until 360. */
    fun bearing(a: LatLon, b: LatLon): Double {
        val lat1 = rad(a.lat)
        val lat2 = rad(b.lat)
        val dLon = rad(b.lon - a.lon)
        val x = sin(dLon) * cos(lat2)
        val y = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (deg(atan2(x, y)) + 360) % 360
    }

    /**
     * Distance from [p] to the segment [a]-[b] and where along it the closest point lies (0..1), on an
     * equirectangular projection around [p].
     */
    fun toSegment(p: LatLon, a: LatLon, b: LatLon): Pair<Double, Double> {
        val k = cos(rad(p.lat))
        fun x(q: LatLon) = rad(q.lon) * k * EARTH_RADIUS_M
        fun y(q: LatLon) = rad(q.lat) * EARTH_RADIUS_M
        val (px, py) = x(p) to y(p)
        val (ax, ay) = x(a) to y(a)
        val dx = x(b) - ax
        val dy = y(b) - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        return hypot(px - (ax + t * dx), py - (ay + t * dy)) to t
    }

    fun rad(d: Double): Double = d * PI / 180

    fun deg(r: Double): Double = r * 180 / PI
}

/** A route's line with the distance travelled at each vertex, for locating a position along it. */
class Polyline(val points: List<LatLon>) {
    init {
        require(points.size >= 2) { "a line needs two points, got ${points.size}" }
    }

    /** Metres from the start at each point. */
    val cumulative: DoubleArray = DoubleArray(points.size).also { c ->
        for (i in 1 until points.size) c[i] = c[i - 1] + Geo.distance(points[i - 1], points[i])
    }

    val length: Double get() = cumulative.last()

    /** Where [p] is relative to the line: how far off it and how far along it, in metres. */
    fun locate(p: LatLon): Located {
        var best = Located(Double.MAX_VALUE, 0.0, 0)
        for (i in 0 until points.size - 1) {
            val (off, t) = Geo.toSegment(p, points[i], points[i + 1])
            if (off < best.offRoute) best = Located(off, cumulative[i] + t * (cumulative[i + 1] - cumulative[i]), i)
        }
        return best
    }

    /** The point [along] metres from the start (clamped to the line). */
    fun pointAt(along: Double): LatLon {
        val d = along.coerceIn(0.0, length)
        val i = segmentAt(d)
        val seg = cumulative[i + 1] - cumulative[i]
        val t = if (seg == 0.0) 0.0 else (d - cumulative[i]) / seg
        val a = points[i]
        val b = points[i + 1]
        return LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
    }

    /** Direction of travel [along] metres from the start. */
    fun bearingAt(along: Double): Double {
        val i = segmentAt(along.coerceIn(0.0, length))
        return Geo.bearing(points[i], points[i + 1])
    }

    private fun segmentAt(d: Double): Int {
        for (i in 0 until points.size - 1) if (cumulative[i + 1] >= d) return i
        return points.size - 2
    }

    data class Located(val offRoute: Double, val along: Double, val segment: Int)
}
