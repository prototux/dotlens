package net.prototux.nothingeven.core.providers.nav

import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.BuildResult
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.time.TimeSource

/**
 * Navigate's servers as the Providers screen sets them up (D28, D44): the `geocoder` (Nominatim), the picked
 * `router` ([routerId]: `osrm` or `valhalla`) and the `map_tiles` values. Values left out use the public servers.
 */
data class NavServers(
    val geocoder: Map<String, SettingValue> = emptyMap(),
    val routerId: String = OsrmFactory.id,
    val router: Map<String, SettingValue> = emptyMap(),
    val tiles: Map<String, SettingValue> = emptyMap(),
)

/**
 * Builds Navigate's geocoder, router and map tiles (D28, D14). Tiles need a platform [TileDecoder] and one of the
 * maps switched on ([maps]); without them there are no tiles and Navigate shows turns only. A server whose values
 * do not pass its schema is left out and logged.
 */
object NavProviders {
    /** OSM's tile usage policy (operations.osmfoundation.org/policies/tiles): attribution, low volume, a User-Agent. */
    const val OSM_TILES = "https://tile.openstreetmap.org/{z}/{x}/{y}.png"
    const val OSM_ATTRIBUTION = "© OpenStreetMap contributors"

    /** The routers by provider id. */
    val ROUTERS: List<ProviderFactory<*, RouterProvider>> = listOf(OsrmFactory, ValhallaFactory)

    fun build(
        servers: NavServers,
        http: HttpFactory,
        decoder: TileDecoder?,
        maps: Boolean = true,
        timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
        log: (String) -> Unit = {},
    ): ProviderSet {
        val out = ProviderSet.Builder()
        when (val g = NominatimFactory.build(servers.geocoder, http)) {
            is BuildResult.Built -> out.add(GeocoderProvider, g.provider)
            is BuildResult.Invalid -> log("navigate: geocoder needs ${g.errors.joinToString { it.message }}")
        }
        val routerFactory = ROUTERS.firstOrNull { it.id == servers.routerId }
        when (val r = routerFactory?.build(servers.router, http)) {
            null -> log("navigate: no router '${servers.routerId}' in this build")
            is BuildResult.Built -> out.add(RouterProvider, r.provider)
            is BuildResult.Invalid -> log("navigate: router needs ${r.errors.joinToString { it.message }}")
        }
        if (decoder != null && maps) {
            when (val t = MapTilesFactory(decoder, timeSource).build(servers.tiles, http)) {
                is BuildResult.Built -> out.add(MapTileProvider, t.provider)
                is BuildResult.Invalid -> log("navigate: map tiles need ${t.errors.joinToString { it.message }}")
            }
        }
        return out.build()
    }
}
