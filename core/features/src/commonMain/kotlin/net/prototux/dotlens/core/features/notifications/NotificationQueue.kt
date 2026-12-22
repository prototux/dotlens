package net.prototux.dotlens.core.features.notifications

import net.prototux.dotlens.core.device.GlassesNotification

/**
 * Notifications waiting for the rate limit. An update of a waiting notification (same app and id, e.g. a
 * download's progress) replaces it in place; beyond [capacity] the oldest is dropped. Not thread-safe.
 */
internal class NotificationQueue(private val capacity: Int) {
    enum class Offer { Queued, Coalesced, DroppedOldest }

    private val items = ArrayDeque<GlassesNotification>()

    val size: Int get() = items.size

    fun offer(n: GlassesNotification): Offer {
        val same = items.indexOfFirst { it.appId == n.appId && it.id == n.id }
        if (same >= 0) {
            items[same] = n
            return Offer.Coalesced
        }
        items.addLast(n)
        if (items.size <= capacity) return Offer.Queued
        items.removeFirst()
        return Offer.DroppedOldest
    }

    /** True when [id] was still waiting. */
    fun remove(id: Long): Boolean = items.removeAll { it.id == id }

    fun poll(): GlassesNotification? = items.removeFirstOrNull()
}
