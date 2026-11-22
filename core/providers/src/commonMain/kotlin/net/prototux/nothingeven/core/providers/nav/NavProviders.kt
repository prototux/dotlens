package net.prototux.nothingeven.core.providers.nav

import net.prototux.nothingeven.core.data.config.NavigationConfig
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.BuildResult
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.time.TimeSource

/**
 * Navigate's geocoder, router and map tiles as `[navigation]` picks them (D28, D14). Empty URLs use the public
 * servers. Tiles need a platform [TileDecoder]; without one (or with both maps off) there are no tiles and
 * Navigate shows turns only.
 */
object NavProviders {
    /** OSM's tile usage policy (operations.osmfoundation.org/policies/tiles): attribution, low volume, a User-Agent. */
    const val OSM_TILES = "https://tile.openstreetmap.org/{z}/{x}/{y}.png"
    const val OSM_ATTRIBUTION = "© OpenStreetMap contributors"

    fun build(
        n: NavigationConfig,
        http: HttpFactory,
        decoder: TileDecoder?,
        timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
        log: (String) -> Unit = {},
    ): ProviderSet {
        val out = ProviderSet.Builder()
        val ua = n.userAgent.ifBlank { NavUserAgent.DEFAULT }
        val geocoder = NominatimFactory.build(endpoint(n.geocoderUrl, ua), http)
        if (geocoder is BuildResult.Built) out.add(GeocoderProvider, geocoder.provider) else log("navigate: geocoder $geocoder")
        val routerFactory: ProviderFactory<*, RouterProvider> = if (n.router == "valhalla") ValhallaFactory else OsrmFactory
        val router = routerFactory.build(endpoint(n.routerUrl, ua), http)
        if (router is BuildResult.Built) out.add(RouterProvider, router.provider) else log("navigate: router $router")
        if (decoder != null && (n.minimap || n.overviewMap)) out.add(MapTileProvider, tiles(n, ua, http, decoder, timeSource))
        return out.build()
    }

    private fun tiles(n: NavigationConfig, ua: String, http: HttpFactory, decoder: TileDecoder, time: TimeSource.WithComparableMarks): MapTileProvider {
        fun osm() = RasterTiles(
            RasterTilesConfig(OSM_TILES, OSM_ATTRIBUTION, perMinute = n.osmTilesPerMinute),
            http.client(FeatureId("provider:map_tiles/osm")) { NavUserAgent.install(this, ua) }, decoder, time,
        )
        if (n.tileUrl.isBlank()) return osm()
        val own = RasterTiles(
            RasterTilesConfig(n.tileUrl.trim(), n.tileAttribution.ifBlank { OSM_ATTRIBUTION }),
            http.client(FeatureId("provider:map_tiles/own")) { NavUserAgent.install(this, ua) }, decoder, time,
        )
        return if (n.osmFallback) FallbackTiles(own, osm()) else own
    }

    private fun endpoint(url: String, ua: String): Map<String, SettingValue> = buildMap {
        url.trim().takeIf { it.isNotEmpty() }?.let { put("base_url", SettingValue.Text(it)) }
        put("user_agent", SettingValue.Text(ua))
    }
}
