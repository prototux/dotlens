package net.prototux.nothingeven.platform.desktop.ui.notify

import java.io.IOException

class NotificationsException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The org.freedesktop.Notifications calls the notifier needs (Desktop Notifications Specification 1.2), with
 * plain types so its logic is testable without a bus. Calls block and throw [NotificationsException].
 */
internal interface NotificationsBus : AutoCloseable {
    fun capabilities(): List<String>

    /** Returns the server's id; [replacesId] 0 asks for a new notification. */
    fun notify(appName: String, replacesId: Int, summary: String, body: String, actions: List<String>): Int

    /** [onAction] gets (notification id, action key) for every ActionInvoked signal; close the result to stop. */
    fun onAction(onAction: (Int, String) -> Unit): AutoCloseable
}
