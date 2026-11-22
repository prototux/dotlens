package net.prototux.nothingeven.core.providers.nav

import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.settings.SettingError
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.time.TimeSource

/** [url] empty: OSM's public tiles only. */
data class MapTilesConfig(
    val url: String,
    val attribution: String,
    val osmFallback: Boolean,
    val osmPerMinute: Int,
    val userAgent: String,
)

/**
 * Navigate's map tiles as a provider (D44; was `[navigation] tile_url` and its neighbours): the user's raster tile
 * server with OSM's public tiles as the fallback, capped per OSM's tile policy. Tiles are drawn with the platform's
 * [decoder]; the registry the Providers screen lists from has none, which is enough to test the server.
 */
class MapTilesFactory(
    private val decoder: TileDecoder? = null,
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : ProviderFactory<MapTilesConfig, MapTileProvider> {
    override val kind: ProviderKind<MapTileProvider> = MapTileProvider
    override val id = ID
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("url", SettingType.Text, "Tile server", help = "https://tiles.example/{z}/{x}/{y}.png; empty: OpenStreetMap's"),
            SettingField("attribution", SettingType.Text, "Attribution", help = "Shown with the map; empty: ${NavProviders.OSM_ATTRIBUTION}"),
            SettingField("osm_fallback", SettingType.Flag, "Use OpenStreetMap's tiles when yours fail", default = SettingValue.Flag(true)),
            SettingField(
                "osm_per_minute", SettingType.Integer, "OpenStreetMap tiles per minute",
                default = SettingValue.Integer(OSM_PER_MINUTE.toLong()), range = 1.0..120.0,
            ),
            SettingField("user_agent", SettingType.Text, "User-Agent", default = SettingValue.Text(NavUserAgent.DEFAULT)),
        ),
        listOf(::templateProblem),
    )

    override fun config(values: SettingValues) = MapTilesConfig(
        url = values.textOrNull("url").orEmpty().trim(),
        attribution = values.textOrNull("attribution").orEmpty().trim(),
        osmFallback = values.flag("osm_fallback"),
        osmPerMinute = values.int("osm_per_minute").toInt(),
        userAgent = values.text("user_agent"),
    )

    override fun create(cfg: MapTilesConfig, http: HttpFactory): MapTileProvider {
        fun osm() = RasterTiles(
            RasterTilesConfig(NavProviders.OSM_TILES, NavProviders.OSM_ATTRIBUTION, perMinute = cfg.osmPerMinute),
            http.client(FeatureId("provider:map_tiles/osm")) { NavUserAgent.install(this, cfg.userAgent) }, decoder, timeSource,
        )
        if (cfg.url.isEmpty()) return osm()
        val own = RasterTiles(
            RasterTilesConfig(cfg.url, cfg.attribution.ifEmpty { NavProviders.OSM_ATTRIBUTION }),
            http.client(FeatureId("provider:map_tiles/own")) { NavUserAgent.install(this, cfg.userAgent) }, decoder, timeSource,
        )
        return if (cfg.osmFallback) FallbackTiles(own, osm()) else own
    }

    private fun templateProblem(v: SettingValues): SettingError? {
        val url = v.textOrNull("url").orEmpty().trim()
        return when {
            url.isEmpty() -> null
            !url.startsWith("https://") && !url.startsWith("http://") -> SettingError("url", "Tile server must start with http:// or https://")
            listOf("{z}", "{x}", "{y}").any { it !in url } -> SettingError("url", "Tile server needs {z}, {x} and {y}")
            else -> null
        }
    }

    companion object {
        const val ID = "raster"

        /** OSM's tile policy asks for light use; ours, as schema 2's `osm_tiles_per_minute`. */
        const val OSM_PER_MINUTE = 30
    }
}
