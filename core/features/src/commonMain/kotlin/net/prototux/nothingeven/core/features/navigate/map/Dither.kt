package net.prototux.nothingeven.core.features.navigate.map

import net.prototux.nothingeven.core.device.navigate.Gray4Image

/** 8-bit gray to the glasses' 16 levels with Floyd-Steinberg error diffusion (as v1's Pillow quantize did). */
object Dither {
    fun toGray4(width: Int, height: Int, luma: IntArray): Gray4Image {
        require(luma.size == width * height) { "${luma.size} pixels for ${width}x$height" }
        // Error-carrying copy, in 1/16 steps of a level to stay in integers.
        val work = IntArray(luma.size) { luma[it].coerceIn(0, 255) * 16 }
        val out = ByteArray(luma.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = y * width + x
                val old = work[i].coerceIn(0, 255 * 16)
                val level = (old * 15 + 255 * 8) / (255 * 16)
                out[i] = level.toByte()
                val err = old - level * 17 * 16
                if (x + 1 < width) work[i + 1] += err * 7 / 16
                if (y + 1 < height) {
                    if (x > 0) work[i + width - 1] += err * 3 / 16
                    work[i + width] += err * 5 / 16
                    if (x + 1 < width) work[i + width + 1] += err / 16
                }
            }
        }
        return Gray4Image(width, height, out)
    }
}
