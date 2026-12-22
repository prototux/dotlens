package net.prototux.dotlens.platform.android.notify

import android.app.Notification
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import net.prototux.dotlens.platform.android.nav.CoMapsNavigation
import kotlin.time.Instant

/**
 * Hands every posted phone notification to the Application's [PhoneNotificationFeed] (the Application
 * implements [PhoneNotificationFeed.Host]). Declared in the app manifest with
 * `BIND_NOTIFICATION_LISTENER_SERVICE`; the user grants access in system settings.
 */
class PhoneNotificationListener : NotificationListenerService() {
    private val labels = HashMap<String, String>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // CoMaps' ongoing navigation notification is Navigate's guidance (D28); the feed below drops it as ongoing.
        (application as? CoMapsNavigation.Host)?.coMaps?.posted(sbn)
        val feed = (application as? PhoneNotificationFeed.Host)?.notificationFeed
        if (feed == null) {
            Log.w(TAG, "the Application does not provide a PhoneNotificationFeed; notification ignored")
            return
        }
        feed.offer(phoneNotificationOf(sbn))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        (application as? CoMapsNavigation.Host)?.coMaps?.removed(sbn)
        (application as? PhoneNotificationFeed.Host)?.notificationFeed?.removed(sbn.key)
    }

    private fun phoneNotificationOf(sbn: StatusBarNotification): PhoneNotification {
        val n = sbn.notification
        val extras = n.extras
        return PhoneNotification(
            key = sbn.key,
            packageName = sbn.packageName,
            appName = labelOf(sbn.packageName),
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            // The expanded text is the whole message; the collapsed one is often cut.
            text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
                ?.toString(),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            postedAt = Instant.fromEpochMilliseconds(sbn.postTime),
            ongoing = sbn.isOngoing,
            groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
        )
    }

    /**
     * The app's label; the package name when it is not visible to us. Whether a bound listener sees every
     * posting package under Android 11 package visibility is unverified on hardware.
     */
    private fun labelOf(packageName: String): String = labels.getOrPut(packageName) {
        try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            packageName
        }
    }

    private companion object {
        const val TAG = "DotLens.notify"
    }
}
