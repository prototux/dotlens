package net.prototux.nothingeven.core.features.navigate.map

import net.prototux.nothingeven.core.device.navigate.Gray4Image
import net.prototux.nothingeven.core.device.navigate.MapSize
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.nav.Geo
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.MapTileProvider
import net.prototux.nothingeven.core.providers.nav.Polyline
import net.prototux.nothingeven.core.providers.nav.RasterTile
import net.prototux.nothingeven.core.providers.nav.WebMercator
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Draws the glasses' maps (PLAN §4b, P5): raster tiles around the position, cropped to [MapSize] and turned so
 * [Frame.rotationDeg] points up, the route and the position on top, dithered to 16 levels.
 *
 * The glasses light what is bright, so a normal light map would light the whole display. [Levels] maps the
 * tile's dominant (background) gray to black and stretches what is brighter (roads, which are white on OSM-style
 * tiles) to full: roads glow, the rest stays dark. Missing tiles are drawn black.
 */
class MapRenderer(private val tiles: MapTileProvider) {
    /** What to draw: [center] at [zoom], the map turned so [rotationDeg] (clockwise from north) points up. */
    data class Frame(val center: LatLon, val zoom: Int, val rotationDeg: Double = 0.0)

    suspend fun render(size: MapSize, frame: Frame, route: Polyline?, position: LatLon?): Gray4Image {
        val view = View(size, frame, tiles.tileSize)
        val fetched = fetch(view)
        val luma = IntArray(size.width * size.height)
        for (v in 0 until size.height) {
            for (u in 0 until size.width) {
                val (gx, gy) = view.toWorld(u.toDouble(), v.toDouble())
                luma[v * size.width + u] = sample(fetched, view, gx, gy)
            }
        }
        Levels.backgroundToBlack(luma)
        val canvas = Canvas(size.width, size.height, luma)
        route?.let { line ->
            val pts = line.points.map { view.toScreen(it) }
            canvas.polyline(pts, ROUTE_OUTLINE, BLACK)
            canvas.polyline(pts, ROUTE_CORE, WHITE)
        }
        position?.let { p ->
            val (x, y) = view.toScreen(p)
            canvas.disc(x, y, MARKER_OUTLINE, BLACK)
            canvas.disc(x, y, MARKER_CORE, WHITE)
        }
        return Dither.toGray4(size.width, size.height, luma)
    }

    private suspend fun fetch(view: View): Map<Pair<Int, Int>, RasterTile> {
        val n = WebMercator.tiles(view.zoom)
        val out = mutableMapOf<Pair<Int, Int>, RasterTile>()
        for (ty in view.tileRows()) {
            if (ty !in 0 until n) continue
            for (tx in view.tileColumns()) {
                val wrapped = ((tx % n) + n) % n
                val r = tiles.tile(view.zoom, wrapped, ty)
                if (r is ProviderResult.Ok) out[tx to ty] = r.value
            }
        }
        return out
    }

    private fun sample(fetched: Map<Pair<Int, Int>, RasterTile>, view: View, gx: Double, gy: Double): Int {
        val ts = view.tileSize
        val tx = floor(gx / ts).toInt()
        val ty = floor(gy / ts).toInt()
        val tile = fetched[tx to ty] ?: return BLACK
        val px = (gx - tx * ts).toInt().coerceIn(0, tile.width - 1)
        val py = (gy - ty * ts).toInt().coerceIn(0, tile.height - 1)
        return tile[px, py]
    }

    /** Screen pixels <-> global Web Mercator pixels for one frame. */
    private class View(val size: MapSize, frame: Frame, val tileSize: Int) {
        val zoom = frame.zoom
        private val cx = WebMercator.x(frame.center.lon, zoom, tileSize)
        private val cy = WebMercator.y(frame.center.lat, zoom, tileSize)
        private val cosA = cos(Geo.rad(frame.rotationDeg))
        private val sinA = sin(Geo.rad(frame.rotationDeg))
        private val halfW = size.width / 2.0
        private val halfH = size.height / 2.0

        /** A screen offset turned clockwise by the rotation is the world offset (screen up = [Frame.rotationDeg]). */
        fun toWorld(u: Double, v: Double): Pair<Double, Double> {
            val dx = u - halfW
            val dy = v - halfH
            return (cx + dx * cosA - dy * sinA) to (cy + dx * sinA + dy * cosA)
        }

        fun toScreen(p: LatLon): Pair<Double, Double> {
            val wx = WebMercator.x(p.lon, zoom, tileSize) - cx
            val wy = WebMercator.y(p.lat, zoom, tileSize) - cy
            return (halfW + wx * cosA + wy * sinA) to (halfH - wx * sinA + wy * cosA)
        }

        private val corners = listOf(0.0 to 0.0, size.width.toDouble() to 0.0, 0.0 to size.height.toDouble(), size.width.toDouble() to size.height.toDouble())
            .map { (u, v) -> toWorld(u, v) }

        fun tileColumns(): IntRange = range(corners.map { it.first })

        fun tileRows(): IntRange = range(corners.map { it.second })

        private fun range(values: List<Double>): IntRange =
            floor(values.min() / tileSize).toInt()..floor(values.max() / tileSize).toInt()
    }

    companion object {
        const val BLACK = 0
        const val WHITE = 255

        /** Line and marker radii in pixels. */
        private const val ROUTE_OUTLINE = 3.0
        private const val ROUTE_CORE = 1.5
        private const val MARKER_OUTLINE = 6.0
        private const val MARKER_CORE = 4.0
    }
}

/** Contrast for a light-on-dark display. */
internal object Levels {
    /**
     * The most common gray (a map's background) becomes black and the brightest 255; darker than the background
     * is black too. A flat picture (one gray) comes out black.
     */
    fun backgroundToBlack(luma: IntArray) {
        if (luma.isEmpty()) return
        val histogram = IntArray(256)
        luma.forEach { histogram[it]++ }
        val background = histogram.indices.maxBy { histogram[it] }
        val brightest = luma.max()
        if (brightest <= background) {
            luma.fill(MapRenderer.BLACK)
            return
        }
        val span = brightest - background
        for (i in luma.indices) luma[i] = ((luma[i] - background) * 255 / span).coerceIn(0, 255)
    }
}
