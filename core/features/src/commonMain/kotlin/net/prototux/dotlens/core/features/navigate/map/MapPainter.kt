package net.prototux.nothingeven.core.features.navigate.map

import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.navigate.MapSize
import net.prototux.nothingeven.core.device.navigate.NavigationPort
import net.prototux.nothingeven.core.features.navigate.MapView
import net.prototux.nothingeven.core.providers.nav.Geo
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.MapTileProvider
import net.prototux.nothingeven.core.providers.nav.Polyline
import net.prototux.nothingeven.core.providers.nav.WebMercator
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * When the maps go to the glasses. A map is several KiB over BLE, so the small map is redrawn only after the
 * user moved [MOVE_M] or turned [TURN_DEG], and not more often than [MIN_INTERVAL]; the overview once per route.
 * Our numbers, not the official app's (it uses "a timer", `PROTOCOL_NATIVE.md` §7).
 */
class MapPainter(
    tiles: MapTileProvider,
    private val port: NavigationPort,
    private val time: TimeSource.WithComparableMarks,
    private val zoom: Int,
    private val miniMap: Boolean,
    private val overviewMap: Boolean,
    /** Draw the small map heading-up here (rotationAngle 0) instead of letting the glasses turn it. */
    private val rotateOnPhone: Boolean,
    private val log: (String) -> Unit = {},
) {
    private val renderer = MapRenderer(tiles)
    private val tileSize = tiles.tileSize
    private var overviewOf: Polyline? = null
    private var lastMini: Triple<LatLon, Double, TimeMark>? = null

    suspend fun update(view: MapView) {
        if (overviewMap && overviewOf !== view.route) {
            overviewOf = view.route
            val size = port.overviewMapSize
            val frame = overviewFrame(view.route, size)
            report("overview", port.overviewMap(renderer.render(size, frame, view.route, view.position)))
        }
        if (miniMap && miniDue(view)) {
            lastMini = Triple(view.position, view.heading, time.markNow())
            val rotation = if (rotateOnPhone) view.heading else 0.0
            val img = renderer.render(port.miniMapSize, MapRenderer.Frame(view.position, zoom, rotation), view.route, view.position)
            report("mini", port.miniMap(img, if (rotateOnPhone) 0 else view.heading.toInt()))
        }
    }

    private fun miniDue(view: MapView): Boolean {
        val (at, heading, mark) = lastMini ?: return true
        if (mark.elapsedNow() < MIN_INTERVAL) return false
        val turned = abs(((view.heading - heading + 540) % 360) - 180)
        return Geo.distance(at, view.position) >= MOVE_M || turned >= TURN_DEG
    }

    /** The whole route, north up, at the closest zoom (not above [zoom]) that fits it with a margin. */
    private fun overviewFrame(route: Polyline, size: MapSize): MapRenderer.Frame {
        val lats = route.points.map { it.lat }
        val lons = route.points.map { it.lon }
        val center = LatLon((lats.min() + lats.max()) / 2, (lons.min() + lons.max()) / 2)
        val z = (zoom downTo MIN_OVERVIEW_ZOOM).firstOrNull { z ->
            val w = WebMercator.x(lons.max(), z, tileSize) - WebMercator.x(lons.min(), z, tileSize)
            val h = WebMercator.y(lats.min(), z, tileSize) - WebMercator.y(lats.max(), z, tileSize)
            w <= size.width * FILL && h <= size.height * FILL
        } ?: MIN_OVERVIEW_ZOOM
        return MapRenderer.Frame(center, z)
    }

    private fun report(which: String, r: PortResult) {
        if (r != PortResult.Ok) log("navigate: $which map $r")
    }

    companion object {
        const val MOVE_M = 15.0
        const val TURN_DEG = 20.0
        val MIN_INTERVAL: Duration = 5.seconds

        private const val MIN_OVERVIEW_ZOOM = 3
        private const val FILL = 0.85
    }
}
