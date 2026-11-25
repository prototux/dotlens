package net.prototux.nothingeven.platform.android.permissions

import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

// Plain functions for the UI: it asks for [missingRuntimePermissions] with the Activity Result API and sends
// the user to [notificationListenerSettings] for the one permission that has no runtime prompt.

/** Manifest permission names, spelled out so [runtimePermissions] is testable on the JVM. */
object Permission {
    const val BLUETOOTH_SCAN = "android.permission.BLUETOOTH_SCAN"
    const val BLUETOOTH_CONNECT = "android.permission.BLUETOOTH_CONNECT"
    const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"

    /** Asked when the phone calendar feeds the dashboard ([featurePermissions]). */
    const val READ_CALENDAR = "android.permission.READ_CALENDAR"

    /** Asked by the Even AI phone-mic capture before it records. */
    const val RECORD_AUDIO = "android.permission.RECORD_AUDIO"

    /** Asked by Navigate before a trip on the phone's GPS; the link service's `location` type needs it too. */
    const val ACCESS_FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION"

    /** `Build.VERSION_CODES.TIRAMISU`, the first release with a POST_NOTIFICATIONS runtime prompt. */
    const val POST_NOTIFICATIONS_SINCE = 33
}

/**
 * The runtime permissions the link needs on [sdkInt]: scan and connect (API 31+, minSdk), and from API 33
 * the right to post the foreground-service notification. RECORD_AUDIO joins with the microphone.
 */
fun runtimePermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> = buildList {
    add(Permission.BLUETOOTH_SCAN)
    add(Permission.BLUETOOTH_CONNECT)
    if (sdkInt >= Permission.POST_NOTIFICATIONS_SINCE) add(Permission.POST_NOTIFICATIONS)
}

/** The permissions the chosen features need on top of [runtimePermissions], asked only once a feature is chosen. */
fun featurePermissions(phoneCalendar: Boolean): List<String> = if (phoneCalendar) listOf(Permission.READ_CALENDAR) else emptyList()

fun missingRuntimePermissions(context: Context, phoneCalendar: Boolean = false): List<String> =
    (runtimePermissions() + featurePermissions(phoneCalendar)).filterNot { granted(context, it) }

fun granted(context: Context, permission: String): Boolean =
    context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** BLUETOOTH_CONNECT is the one the foreground service of type `connectedDevice` needs before it starts. */
fun canStartLinkService(context: Context): Boolean = granted(context, Permission.BLUETOOTH_CONNECT)

fun bluetoothEnabled(context: Context): Boolean =
    context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

/** [listener] is the app's `NotificationListenerService` component. */
fun notificationListenerGranted(context: Context, listener: ComponentName): Boolean =
    context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(listener)

/**
 * The system pages where the user grants notification access to [listener], to try in order: its own page
 * (API 30+), then the list of all apps, for phones whose settings app lacks the first.
 */
fun notificationListenerSettings(listener: ComponentName): List<Intent> = listOf(
    Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString()),
    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
).map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
