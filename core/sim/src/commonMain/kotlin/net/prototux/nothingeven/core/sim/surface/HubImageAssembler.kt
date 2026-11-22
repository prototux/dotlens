package net.prototux.nothingeven.core.sim.surface

import net.prototux.nothingeven.core.sim.HubContainer

/**
 * Puts an EvenHub image back together from its `f1=3` chunks (`G2_BLE_PROTOCOL.md` §6.5): chunks of one push share
 * a session nonce and the total size; a new nonce starts over. Once the bytes reach the total the BMP is decoded
 * and the container shows it ([HubContainer.Image.pixels]); a BMP the firmware would not paint leaves the old
 * picture and is reported through [note]. Chunks may arrive in any order; a missing one keeps the image incomplete.
 */
internal class HubImageAssembler(private val note: (String) -> Unit) {
    private class Transfer(val session: Int, val total: Int, val parts: MutableMap<Int, ByteArray> = mutableMapOf())

    private val transfers = mutableMapOf<Int, Transfer>()

    /** A new page (launch or rebuild) drops every half-sent image. */
    fun clear() = transfers.clear()

    /** [image] after one chunk arrived. */
    fun add(image: HubContainer.Image, session: Int, total: Int, index: Int, data: ByteArray): HubContainer.Image {
        val t = transfers[image.id]?.takeIf { it.session == session && it.total == total }
            ?: Transfer(session, total).also { transfers[image.id] = it }
        t.parts[index] = data
        val received = t.parts.values.sumOf { it.size }
        val shown = image.copy(received = received, total = total, largestChunk = maxOf(image.largestChunk, data.size))
        if (received < total || t.parts.keys != (0 until t.parts.size).toSet()) return shown
        transfers.remove(image.id)
        val bmp = (0 until t.parts.size).fold(ByteArray(0)) { acc, i -> acc + t.parts.getValue(i) }
        return when (val r = SimBmp4.decode(bmp)) {
            is SimBmp4.Result.Bad -> shown.also { note("image ${image.id} not painted: ${r.reason}") }
            // Inferred, unverified on hardware: a BMP of another size than its container is not painted.
            is SimBmp4.Result.Image -> when {
                r.image.width != image.width || r.image.height != image.height -> shown.also {
                    note("image ${image.id} not painted: ${r.image.width}x${r.image.height} BMP for a ${image.width}x${image.height} container")
                }
                else -> shown.copy(pixels = r.image, paints = image.paints + 1)
            }
        }
    }
}
