package net.prototux.nothingeven.core.device.surface

/**
 * A small drawing area of 16 grey levels (0 off, 15 brightest) for an image container. [packed] gives the bytes
 * [net.prototux.nothingeven.core.device.ContainerSurface.image] takes. Drawing outside the canvas is clipped.
 */
class Gray4Canvas(val width: Int, val height: Int) {
    init {
        require(width > 0 && height > 0) { "empty canvas ${width}x$height" }
    }

    private val levels = ByteArray(width * height)

    operator fun get(x: Int, y: Int): Int = levels[y * width + x].toInt()

    fun clear(level: Int = 0) = levels.fill(level(level))

    fun set(x: Int, y: Int, level: Int) {
        if (x in 0 until width && y in 0 until height) levels[y * width + x] = level(level)
    }

    fun fillRect(x: Int, y: Int, w: Int, h: Int, level: Int) {
        val v = level(level)
        val x0 = maxOf(x, 0)
        val x1 = minOf(x + w, width)
        if (x1 <= x0) return
        for (row in maxOf(y, 0) until minOf(y + h, height)) levels.fill(v, row * width + x0, row * width + x1)
    }

    /** A one-pixel outline of the rectangle. */
    fun strokeRect(x: Int, y: Int, w: Int, h: Int, level: Int) {
        fillRect(x, y, w, 1, level)
        fillRect(x, y + h - 1, w, 1, level)
        fillRect(x, y, 1, h, level)
        fillRect(x + w - 1, y, 1, h, level)
    }

    /** Rows top-down, two pixels per byte, high nibble first; an odd width pads the last byte of a row with 0. */
    fun packed(): ByteArray {
        val stride = packedStride(width)
        val out = ByteArray(stride * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val v = levels[y * width + x].toInt()
                val i = y * stride + x / 2
                val nibble = if (x % 2 == 0) v shl 4 else v
                out[i] = (out[i].toInt() or nibble).toByte()
            }
        }
        return out
    }

    private fun level(level: Int): Byte {
        require(level in 0..MAX_LEVEL) { "grey level $level is outside 0..$MAX_LEVEL" }
        return level.toByte()
    }

    companion object {
        const val MAX_LEVEL = 15

        fun packedStride(width: Int): Int = (width + 1) / 2

        /** Bytes [packed] returns for a [width] x [height] canvas. */
        fun packedSize(width: Int, height: Int): Int = packedStride(width) * height
    }
}
