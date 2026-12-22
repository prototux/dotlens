package net.prototux.dotlens.platform.android.notify

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import net.prototux.dotlens.core.device.GlassesNotification
import kotlin.time.Instant

/** The fields of a `StatusBarNotification` the glasses can use, extracted by [PhoneNotificationListener]. */
data class PhoneNotification(
    /** `StatusBarNotification.key`: stable across updates of one notification. */
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String?,
    val text: String?,
    val subText: String?,
    val postedAt: Instant,
    val ongoing: Boolean,
    val groupSummary: Boolean,
)

/**
 * Turns phone notifications into [GlassesNotification] events. Dropped: our own, ongoing ones (media,
 * navigation, this app's service), group summaries (their children arrive on their own), empty ones, apps
 * [isAllowed] rejects (the allowed-apps list from config), and reposts of a notification whose title and
 * text did not change.
 *
 * Events are not replayed: a notification posted while nobody collects is lost, never shown late.
 */
class PhoneNotificationFeed(
    private val ownPackage: String,
    private val isAllowed: (packageName: String) -> Boolean,
) {
    /** Implemented by the Application, which is how the system-created listener finds the feed. */
    interface Host {
        val notificationFeed: PhoneNotificationFeed
    }

    private val flow = MutableSharedFlow<GlassesNotification>(
        extraBufferCapacity = BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<GlassesNotification> = flow.asSharedFlow()

    private val gone = MutableSharedFlow<Long>(extraBufferCapacity = BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Ids of [events] whose notification left the phone. */
    val dismissed: SharedFlow<Long> = gone.asSharedFlow()

    /** The event last made of each notification, by [PhoneNotification.key]. */
    private val lastId = object : LinkedHashMap<String, Long>(RECENT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > RECENT
    }

    private val lastContent = object : LinkedHashMap<String, Pair<String, String>>(RECENT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, String>>?) = size > RECENT
    }

    /** Ported from evenapp v1 `service/NativeServices.kt` (counter msg_id, starting at 1). */
    private var nextId = 1L

    /** Returns whether [n] became an event. */
    @Synchronized
    fun offer(n: PhoneNotification): Boolean {
        if (n.packageName == ownPackage || n.ongoing || n.groupSummary) return false
        val title = n.title?.trim().orEmpty()
        val body = n.text?.trim().orEmpty()
        if (title.isEmpty() && body.isEmpty()) return false
        if (!isAllowed(n.packageName)) return false
        val content = title to body
        if (lastContent.put(n.key, content) == content) return false
        val event = GlassesNotification(
            id = nextId++,
            appId = n.packageName,
            appName = n.appName,
            title = title,
            body = body,
            postedAt = n.postedAt,
            subtitle = n.subText?.trim()?.takeIf { it.isNotEmpty() },
        )
        lastId[n.key] = event.id
        flow.tryEmit(event) // Never fails: DROP_OLDEST.
        return true
    }

    /** The notification [key] was dismissed, read or withdrawn. */
    @Synchronized
    fun removed(key: String) {
        // The same text may be posted again later, and is then news.
        lastContent.remove(key)
        lastId.remove(key)?.let(gone::tryEmit)
    }

    private companion object {
        const val BUFFER = 64

        /** Keys remembered for repost detection. */
        const val RECENT = 128
    }
}
