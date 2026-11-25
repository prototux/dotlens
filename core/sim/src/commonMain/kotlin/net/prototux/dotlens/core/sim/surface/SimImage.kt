package net.prototux.nothingeven.core.sim.surface

/** What an image container shows: one grey level (0..15) per pixel, rows top-down. Tests compare pixels. */
class SimImage(val width: Int, val height: Int, val levels: ByteArray) {
    init {
        require(levels.size == width * height) { "${levels.size} levels for ${width}x$height" }
    }

    operator fun get(x: Int, y: Int): Int = levels[y * width + x].toInt()

    /** Pixels at [level] or brighter; handy to find a drawn shape. */
    fun lit(level: Int = 1): List<Pair<Int, Int>> =
        (0 until height).flatMap { y -> (0 until width).filter { x -> get(x, y) >= level }.map { x -> x to y } }

    override fun equals(other: Any?): Boolean =
        other is SimImage && other.width == width && other.height == height && other.levels.contentEquals(levels)

    override fun hashCode(): Int = (31 * width + height) * 31 + levels.contentHashCode()

    override fun toString(): String = "SimImage(${width}x$height)"
}

/**
 * Reads the image a phone pushed the way the firmware is documented to (`G2_BLE_PROTOCOL.md` §6.5): an uncompressed
 * 4-bit Windows BMP with a 16-entry linear grey palette. Written here by hand, apart from the driver's encoder, so a
 * mistake in either shows up as a test failure instead of the two agreeing.
 */
internal object SimBmp4 {
    sealed interface Result {
        class Image(val image: SimImage) : Result

        class Bad(val reason: String) : Result
    }

    private const val FILE_HEADER = 14
    private const val PALETTE_AT = FILE_HEADER + 40
    private const val GREYS = 16

    fun decode(b: ByteArray): Result {
        if (b.size < PALETTE_AT + GREYS * 4) return Result.Bad("${b.size} B is too short for a 4-bit BMP")
        if (b[0] != 'B'.code.toByte() || b[1] != 'M'.code.toByte()) return Result.Bad("no BM signature (RAW4 is not painted, §6.5)")
        val offset = u32(b, 10)
        val width = u32(b, 18)
        val rawHeight = u32(b, 22)
        if (u16(b, 28) != 4) return Result.Bad("${u16(b, 28)} bits per pixel, the G2 paints 4")
        if (u32(b, 30) != 0) return Result.Bad("compressed (mode ${u32(b, 30)}), the G2 paints uncompressed BMPs")
        for (i in 0 until GREYS) {
            val at = PALETTE_AT + i * 4
            val grey = 0x11 * i
            if ((0..2).any { b[at + it].toInt() and 0xFF != grey }) return Result.Bad("palette entry $i is not grey level $i")
        }
        val height = if (rawHeight < 0) -rawHeight else rawHeight
        if (width <= 0 || height == 0) return Result.Bad("empty image ${width}x$height")
        val stride = ((width + 1) / 2 + 3) and 3.inv()
        if (offset + stride * height > b.size) return Result.Bad("pixel data ends after the file (${b.size} B)")
        val levels = ByteArray(width * height)
        for (row in 0 until height) {
            // A positive height stores the bottom row first.
            val y = if (rawHeight > 0) height - 1 - row else row
            for (x in 0 until width) {
                val v = b[offset + row * stride + x / 2].toInt()
                levels[y * width + x] = (if (x % 2 == 0) v shr 4 else v).and(0x0F).toByte()
            }
        }
        return Result.Image(SimImage(width, height, levels))
    }

    private fun u16(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, at: Int): Int = u16(b, at) or (u16(b, at + 2) shl 16)
}
