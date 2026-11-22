package net.prototux.nothingeven.core.providers.nav

/** ARGB pixels to [RasterTile] luminance (ITU-R BT.601 weights), transparent parts over white. Shared by the platform decoders. */
object Luma {
    fun tile(width: Int, height: Int, argb: IntArray): RasterTile {
        val out = ByteArray(width * height)
        for (i in out.indices) out[i] = of(argb[i]).toByte()
        return RasterTile(width, height, out)
    }

    fun of(argb: Int): Int {
        val a = (argb ushr 24) and 0xFF
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val y = (299 * r + 587 * g + 114 * b) / 1000
        return (y * a + 255 * (255 - a)) / 255
    }
}
