package net.prototux.nothingeven.core.providers.nav

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.guarded
import net.prototux.nothingeven.core.providers.http.httpError
import net.prototux.nothingeven.core.providers.http.redact
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

data class RasterTilesConfig(
    /** `https://tiles.example.org/{z}/{x}/{y}.png`. */
    val urlTemplate: String,
    val attribution: String,
    val tileSize: Int = 256,
    /** Tile downloads allowed per minute; null: no cap (the user's own server). */
    val perMinute: Int? = null,
    val cachedTiles: Int = 64,
)

/**
 * Raster tiles from a URL template. Tiles are kept in a small in-memory cache (a walk re-renders the same few
 * tiles for minutes) and downloads go one at a time, under [RasterTilesConfig.perMinute] when set: over the cap
 * a tile is reported missing rather than waited for, and the map is drawn without it. Without a [decoder] (the
 * Providers screen's registry has none) tiles cannot be drawn, but the server can still be tested.
 */
class RasterTiles(
    private val cfg: RasterTilesConfig,
    private val http: HttpClient,
    private val decoder: TileDecoder?,
    timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : MapTileProvider, ConnectionTest {
    init {
        require(PLACEHOLDERS.all { it in cfg.urlTemplate }) { "tile URL needs {z}, {x} and {y}: ${redact(cfg.urlTemplate)}" }
    }

    override val attribution: String get() = cfg.attribution
    override val tileSize: Int get() = cfg.tileSize

    private val lock = Mutex()
    private val cache = LinkedHashMap<Triple<Int, Int, Int>, RasterTile>()
    private val limiter = cfg.perMinute?.let { RateWindow(it, timeSource) }

    override suspend fun tile(z: Int, x: Int, y: Int): ProviderResult<RasterTile> = lock.withLock {
        val n = WebMercator.tiles(z)
        if (z < 0 || z > MAX_ZOOM || x !in 0 until n || y !in 0 until n) {
            return@withLock ProviderResult.Failed(ProviderError.BadResponse("no tile $z/$x/$y"))
        }
        val key = Triple(z, x, y)
        cache.remove(key)?.let { hit ->
            cache[key] = hit // most recently used last
            return@withLock ProviderResult.Ok(hit)
        }
        if (limiter != null && !limiter.tryTake()) {
            return@withLock ProviderResult.Failed(ProviderError.Network("tile rate cap of ${cfg.perMinute}/min reached"))
        }
        val r = download(z, x, y)
        if (r is ProviderResult.Ok) {
            cache[key] = r.value
            while (cache.size > cfg.cachedTiles) cache.remove(cache.keys.first())
        }
        r
    }

    /** Fetches the world tile (0/0/0) without drawing it: the server answers with an image body. */
    override suspend fun testConnection(): ProviderResult<String> {
        val url = url(0, 0, 0)
        return guarded(redact(url)) {
            val response = http.get(url)
            if (!response.status.isSuccess()) return@guarded response.httpError()
            val size = response.bodyAsBytes().size
            if (size == 0) ProviderResult.Failed(ProviderError.BadResponse("${redact(url)}: empty tile")) else ProviderResult.Ok("${redact(url)}: tile 0/0/0, $size B")
        }
    }

    private suspend fun download(z: Int, x: Int, y: Int): ProviderResult<RasterTile> {
        val decoder = decoder ?: return ProviderResult.Failed(ProviderError.Source("this platform cannot draw map tiles"))
        val url = url(z, x, y)
        return guarded(redact(url)) {
            val response = http.get(url)
            if (!response.status.isSuccess()) return@guarded response.httpError()
            val tile = decoder.decode(response.bodyAsBytes())
                ?: return@guarded ProviderResult.Failed(ProviderError.BadResponse("${redact(url)}: not an image"))
            ProviderResult.Ok(tile)
        }
    }

    private fun url(z: Int, x: Int, y: Int): String = cfg.urlTemplate.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")

    /** At most [max] takes in any minute. */
    private class RateWindow(private val max: Int, private val time: TimeSource.WithComparableMarks) {
        private val taken = ArrayDeque<TimeMark>()

        fun tryTake(): Boolean {
            while (taken.isNotEmpty() && taken.first().elapsedNow() >= 1.minutes) taken.removeFirst()
            if (taken.size >= max) return false
            taken.addLast(time.markNow())
            return true
        }
    }

    companion object {
        const val MAX_ZOOM = 20
        private val PLACEHOLDERS = listOf("{z}", "{x}", "{y}")
    }
}

/** The user's server first; [fallback] (OSM's, capped) when it fails. */
class FallbackTiles(private val primary: MapTileProvider, private val fallback: MapTileProvider) : MapTileProvider, ConnectionTest {
    /** The user's own server is what the test is about. */
    override suspend fun testConnection(): ProviderResult<String> =
        (primary as? ConnectionTest)?.testConnection() ?: ProviderResult.Ok("no test for this tile server")

    @kotlin.concurrent.Volatile
    private var usedFallback = false

    /** Whichever served the last tile: its attribution is the one to show. */
    override val attribution: String get() = if (usedFallback) fallback.attribution else primary.attribution
    override val tileSize: Int get() = primary.tileSize

    override suspend fun tile(z: Int, x: Int, y: Int): ProviderResult<RasterTile> {
        val r = primary.tile(z, x, y)
        if (r is ProviderResult.Ok || fallback.tileSize != primary.tileSize) return r.also { usedFallback = false }
        return fallback.tile(z, x, y).also { usedFallback = it is ProviderResult.Ok }
    }
}
