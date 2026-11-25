package net.prototux.nothingeven.core.providers.nav

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tan

/** Web Mercator in global pixels at a zoom level: the coordinate system of slippy-map tiles (wiki.osm.org/wiki/Slippy_map_tilenames). */
object WebMercator {
    /** Beyond this latitude the projection is cut off. */
    const val MAX_LAT = 85.05112878

    fun x(lon: Double, zoom: Int, tileSize: Int): Double = (lon + 180) / 360 * worldSize(zoom, tileSize)

    fun y(lat: Double, zoom: Int, tileSize: Int): Double {
        val r = Geo.rad(lat.coerceIn(-MAX_LAT, MAX_LAT))
        return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * worldSize(zoom, tileSize)
    }

    fun lon(x: Double, zoom: Int, tileSize: Int): Double = x / worldSize(zoom, tileSize) * 360 - 180

    fun lat(y: Double, zoom: Int, tileSize: Int): Double {
        val n = PI - 2 * PI * y / worldSize(zoom, tileSize)
        return Geo.deg(atan((exp(n) - exp(-n)) / 2))
    }

    /** Ground metres covered by one pixel at [lat]. */
    fun metresPerPixel(lat: Double, zoom: Int, tileSize: Int): Double =
        cos(Geo.rad(lat)) * 2 * PI * Geo.EARTH_RADIUS_M / worldSize(zoom, tileSize)

    fun worldSize(zoom: Int, tileSize: Int): Double = tileSize.toDouble() * (1L shl zoom)

    fun tiles(zoom: Int): Int = 1 shl zoom
}
