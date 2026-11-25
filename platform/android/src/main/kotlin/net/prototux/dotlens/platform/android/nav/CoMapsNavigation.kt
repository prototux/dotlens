package net.prototux.nothingeven.platform.android.nav

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.service.notification.StatusBarNotification
import android.app.Notification
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import net.prototux.nothingeven.core.features.navigate.HandoffApp
import net.prototux.nothingeven.core.features.navigate.NavUpdate
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.Place
import net.prototux.nothingeven.core.providers.nav.TravelProfile

/**
 * CoMaps as the navigation app (D28): guidance parsed from its navigation notification ([CoMapsParser]), fed by
 * the app's notification listener through [posted] and [removed]; trips started through CoMaps' route link
 * ([NavLinks.coMaps]). [lastPosition] gives the route's start (CoMaps needs one); without it CoMaps opens at the
 * destination. CoMaps cannot be told to stop navigating, so [stop] does nothing.
 */
class CoMapsNavigation(
    private val context: Context,
    private val lastPosition: () -> LatLon?,
    private val log: (String) -> Unit,
) : HandoffApp {
    /** Implemented by the Application, which is how the system-created notification listener finds this. */
    interface Host {
        val coMaps: CoMapsNavigation?
    }

    override val id = "comaps"

    private val parser = CoMapsParser()
    private val updates = MutableSharedFlow<NavUpdate>(extraBufferCapacity = BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override fun guidance(): Flow<NavUpdate> = updates.asSharedFlow()

    /** From `NotificationListenerService.onNotificationPosted`; cheap for other apps' notifications. */
    fun posted(sbn: StatusBarNotification) {
        if (sbn.packageName !in NavLinks.COMAPS_PACKAGES) return
        val n = sbn.notification
        val read = CoMapsNotification(
            packageName = sbn.packageName,
            id = sbn.id,
            channelId = n.channelId,
            title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            icon = largeIconFingerprint(n),
        )
        val step = synchronized(parser) { parser.posted(read) } ?: return
        updates.tryEmit(step)
    }

    fun removed(sbn: StatusBarNotification) {
        if (sbn.packageName !in NavLinks.COMAPS_PACKAGES) return
        if (synchronized(parser) { parser.removed(sbn.packageName, sbn.id, sbn.notification.channelId) }) updates.tryEmit(NavUpdate.Ended)
    }

    override suspend fun navigate(to: Place, profile: TravelProfile): Boolean =
        context.openIn(NavLinks.coMaps(lastPosition(), to, profile), NavLinks.COMAPS_PACKAGES, log)

    override suspend fun stop() = Unit

    /** Draws the large icon into a small bitmap; the fingerprint does not depend on the size. */
    private fun largeIconFingerprint(n: Notification): Long? {
        val drawable = n.getLargeIcon()?.loadDrawable(context) ?: return null
        val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, ICON_PX, ICON_PX)
            drawable.draw(canvas)
            val px = IntArray(ICON_PX * ICON_PX)
            bmp.getPixels(px, 0, ICON_PX, 0, 0, ICON_PX, ICON_PX)
            IconFingerprint.of(ICON_PX, ICON_PX, px)
        } finally {
            bmp.recycle()
        }
    }

    private companion object {
        const val BUFFER = 16
        const val ICON_PX = 64
    }
}
