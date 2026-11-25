package net.prototux.nothingeven.core.providers.nav

import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult

/** A decoded map tile as 8-bit luminance (0 black .. 255 white), row-major, top-down. */
class RasterTile(val width: Int, val height: Int, val luma: ByteArray) {
    init {
        require(width > 0 && height > 0 && luma.size == width * height) { "bad tile ${width}x$height, ${luma.size} B" }
    }

    operator fun get(x: Int, y: Int): Int = luma[y * width + x].toInt() and 0xFF
}

/** Turns a PNG or JPEG tile into luminance. Platform code (ImageIO, BitmapFactory); null for an unreadable image. */
fun interface TileDecoder {
    fun decode(bytes: ByteArray): RasterTile?
}

/**
 * Slippy-map raster tiles (PLAN §2.1, D14). [attribution] must be shown wherever the tiles are (OSM's tiles
 * require "© OpenStreetMap contributors").
 */
interface MapTileProvider : Provider {
    val attribution: String

    /** Pixel size of one tile; 256 for the usual servers. */
    val tileSize: Int

    suspend fun tile(z: Int, x: Int, y: Int): ProviderResult<RasterTile>

    companion object Kind : ProviderKind<MapTileProvider>("map_tiles")
}
