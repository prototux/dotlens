package net.prototux.dotlens.core.features.dashboard

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import net.prototux.dotlens.core.device.DashboardLayout
import net.prototux.dotlens.core.device.DashboardPort
import net.prototux.dotlens.core.device.DashboardWidget
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.features.FeatureContext
import net.prototux.dotlens.core.features.navigate.map.MapRenderer
import net.prototux.dotlens.core.providers.nav.Geo
import net.prototux.dotlens.core.providers.nav.LatLon
import net.prototux.dotlens.core.providers.nav.MapTileProvider
import net.prototux.dotlens.core.providers.nav.PositionSource

/** The dashboard's map: around the wearer, north up, drawn again after they have moved on. */
internal class DashboardMap(private val port: DashboardPort, private val ctx: FeatureContext) {
    suspend fun run(layout: DashboardLayout, positions: PositionSource) {
        val size = port.mapSize(layout) ?: return
        val tiles = ctx.providers.first(MapTileProvider) ?: run {
            ctx.log("dashboard: no map tiles are set up")
            awaitCancellation()
        }
        val renderer = MapRenderer(tiles)
        var at: LatLon? = null
        positions.fixes().conflate().collect { fix ->
            if (at?.let { Geo.distance(it, fix.position) < MOVED_M } == true) return@collect
            val image = renderer.render(size, MapRenderer.Frame(fix.position, ZOOM), route = null, position = fix.position)
            when (val r = port.push(listOf(DashboardWidget.Map(image)))) {
                PortResult.Ok -> at = fix.position
                else -> ctx.log("dashboard: map not shown: $r")
            }
            delay(PAUSE)
        }
    }

    private companion object {
        /** Ours: the map is some 6 KB over a slow link. */
        const val MOVED_M = 50.0
        val PAUSE = 30.seconds
        const val ZOOM = 16
    }
}
