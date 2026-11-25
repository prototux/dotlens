package net.prototux.nothingeven.device.g2.navigate

import net.prototux.nothingeven.core.device.navigate.Gray4Image

/**
 * The only image format the G2 paints: an uncompressed 4-bit Windows BMP (BITMAPFILEHEADER + BITMAPINFOHEADER,
 * 16-entry linear gray palette, index 0 black, rows bottom-up and 4-byte aligned, pixel data at offset 118;
 * `G2_BLE_PROTOCOL.md` §6.5, measured on EvenHub images). `PROTOCOL_NATIVE.md` §7 says Navigate maps are "4 bit
 * BMP" too. Ported from evenapp v1 `python/eveng2/protocol/bmp.py`.
 */
object Bmp4 {
    const val HEADER_BYTES = 14 + 40 + 16 * 4

    fun stride(width: Int): Int = ((width + 1) / 2 + 3) and 3.inv()

    fun size(width: Int, height: Int): Int = HEADER_BYTES + stride(width) * height

    fun encode(img: Gray4Image): ByteArray {
        val stride = stride(img.width)
        val out = ByteArray(HEADER_BYTES + stride * img.height)
        val w = Writer(out)
        // BITMAPFILEHEADER
        w.u8('B'.code).u8('M'.code).u32(out.size).u32(0).u32(HEADER_BYTES)
        // BITMAPINFOHEADER: positive height = bottom-up rows; 2835 px/m = 72 dpi as v1 wrote it.
        w.u32(40).u32(img.width).u32(img.height).u16(1).u16(4).u32(0).u32(stride * img.height)
            .u32(PIXELS_PER_METRE).u32(PIXELS_PER_METRE).u32(16).u32(0)
        for (i in 0 until 16) w.u8(0x11 * i).u8(0x11 * i).u8(0x11 * i).u8(0)
        for (y in 0 until img.height) {
            val row = HEADER_BYTES + (img.height - 1 - y) * stride
            for (x in 0 until img.width step 2) {
                val hi = img[x, y] and 0x0F
                val lo = if (x + 1 < img.width) img[x + 1, y] and 0x0F else 0
                out[row + x / 2] = ((hi shl 4) or lo).toByte()
            }
        }
        return out
    }

    /** The inverse of [encode], for tests and captures; null when [bmp] is not a 4-bit BMP. */
    fun decode(bmp: ByteArray): Gray4Image? {
        if (bmp.size < HEADER_BYTES || bmp[0] != 'B'.code.toByte() || bmp[1] != 'M'.code.toByte()) return null
        val offset = u32(bmp, 10)
        val width = u32(bmp, 18)
        val rawHeight = u32(bmp, 22)
        if (u16(bmp, 28) != 4 || width <= 0 || rawHeight == 0) return null
        val height = if (rawHeight < 0) -rawHeight else rawHeight
        val stride = stride(width)
        if (offset + stride * height > bmp.size) return null
        val levels = ByteArray(width * height)
        for (row in 0 until height) {
            val y = if (rawHeight > 0) height - 1 - row else row
            for (x in 0 until width) {
                val b = bmp[offset + row * stride + x / 2].toInt()
                levels[y * width + x] = (if (x % 2 == 0) (b shr 4) and 0x0F else b and 0x0F).toByte()
            }
        }
        return Gray4Image(width, height, levels)
    }

    private const val PIXELS_PER_METRE = 2835

    private fun u16(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, at: Int): Int = u16(b, at) or (u16(b, at + 2) shl 16)

    private class Writer(private val out: ByteArray) {
        private var at = 0

        fun u8(v: Int) = apply { out[at++] = v.toByte() }

        fun u16(v: Int) = u8(v).u8(v ushr 8)

        fun u32(v: Int) = u16(v).u16(v ushr 16)
    }
}
