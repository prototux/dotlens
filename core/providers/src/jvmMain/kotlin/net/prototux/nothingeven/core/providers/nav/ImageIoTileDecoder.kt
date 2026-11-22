package net.prototux.nothingeven.core.providers.nav

import java.io.ByteArrayInputStream
import java.io.IOException
import javax.imageio.ImageIO

/** Desktop [TileDecoder]: PNG and JPEG through `javax.imageio`. */
object ImageIoTileDecoder : TileDecoder {
    override fun decode(bytes: ByteArray): RasterTile? {
        val img = try {
            ImageIO.read(ByteArrayInputStream(bytes))
        } catch (_: IOException) {
            null
        } ?: return null
        val argb = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        return Luma.tile(img.width, img.height, argb)
    }
}
