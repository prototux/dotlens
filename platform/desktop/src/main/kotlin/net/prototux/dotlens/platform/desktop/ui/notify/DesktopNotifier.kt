package net.prototux.nothingeven.platform.desktop.ui.notify

/**
 * One desktop notification. A later one with the same [key] replaces the earlier (one Even AI answer on
 * screen, not a stack of them).
 */
data class DesktopNotification(val key: String, val title: String, val body: String)

/** Shows notifications on the desktop; [show] returns false when this notifier could not show it. */
interface DesktopNotifier : AutoCloseable {
    fun show(notification: DesktopNotification): Boolean

    override fun close() = Unit
}
