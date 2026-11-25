package net.prototux.nothingeven.device.g2.surface

import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.core.device.navigate.Gray4Image
import net.prototux.nothingeven.device.g2.navigate.Bmp4

/** Image containers on the wire: a 4-bit BMP (the only format the G2 paints, §6.5) in chunks of at most 4096 B. */
internal object HubImages {
    /** §6.5 and §9: every official `f1=3` chunk is at most 4096 B. */
    const val MAX_CHUNK = 4096

    /** Bytes [net.prototux.nothingeven.core.device.ContainerSurface.image] expects for [c]. */
    fun packedSize(c: Container.Image): Int = (c.rect.width + 1) / 2 * c.rect.height

    /** The BMP for [gray4] (rows top-down, two pixels per byte, high nibble first); null when its size is wrong. */
    fun bmp(c: Container.Image, gray4: ByteArray): ByteArray? {
        if (gray4.size != packedSize(c)) return null
        val w = c.rect.width
        val h = c.rect.height
        val stride = (w + 1) / 2
        val levels = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val b = gray4[y * stride + x / 2].toInt()
                levels[y * w + x] = (if (x % 2 == 0) b shr 4 else b).and(0x0F).toByte()
            }
        }
        return Bmp4.encode(Gray4Image(w, h, levels))
    }

    fun chunks(bmp: ByteArray): List<ByteArray> =
        (bmp.indices step MAX_CHUNK).map { bmp.copyOfRange(it, minOf(it + MAX_CHUNK, bmp.size)) }
}
