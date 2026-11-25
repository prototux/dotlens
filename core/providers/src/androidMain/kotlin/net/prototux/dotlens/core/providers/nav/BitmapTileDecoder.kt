package net.prototux.nothingeven.core.providers.nav

import android.graphics.BitmapFactory

/** Android [TileDecoder]: PNG and JPEG through `BitmapFactory`. */
object BitmapTileDecoder : TileDecoder {
    override fun decode(bytes: ByteArray): RasterTile? {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return try {
            val argb = IntArray(bmp.width * bmp.height)
            bmp.getPixels(argb, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            Luma.tile(bmp.width, bmp.height, argb)
        } finally {
            bmp.recycle()
        }
    }
}
