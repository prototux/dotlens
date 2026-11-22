package net.prototux.nothingeven.platform.desktop.ui.notify

import java.util.concurrent.ConcurrentHashMap

/**
 * [DesktopNotifier] on the session's notification server. Clicking a notification (its `default` action, when
 * the server has actions) calls [onActivate], which brings the window up.
 */
class FreedesktopNotifier internal constructor(
    private val bus: NotificationsBus,
    private val onActivate: () -> Unit,
    private val log: (String) -> Unit,
) : DesktopNotifier {
    private val ids = ConcurrentHashMap<String, Int>()
    private val capabilities = try {
        bus.capabilities().toSet()
    } catch (e: NotificationsException) {
        log("notifications: ${e.message}")
        emptySet()
    }
    private val actions = if ("actions" in capabilities) listOf(DEFAULT_ACTION, "Open") else emptyList()
    private val subscription: AutoCloseable? = if (actions.isEmpty()) null else try {
        bus.onAction { id, key -> if (key == DEFAULT_ACTION && id in ids.values) onActivate() }
    } catch (e: NotificationsException) {
        log("notifications: clicks will not open the window (${e.message})")
        null
    }

    override fun show(notification: DesktopNotification): Boolean = try {
        val body = bodyOf(notification.body, markup = "body-markup" in capabilities)
        val id = bus.notify(APP_NAME, ids[notification.key] ?: 0, notification.title, body, actions)
        ids[notification.key] = id
        true
    } catch (e: NotificationsException) {
        log("notifications: ${e.message}")
        false
    }

    override fun close() {
        runCatching { subscription?.close() }
        bus.close()
    }

    companion object {
        const val APP_NAME = "NothingEven"
        private const val DEFAULT_ACTION = "default"

        /** Long answers are cut: the notification points at the app, it does not replace it. */
        const val MAX_BODY = 400

        /** Servers with `body-markup` read a small HTML subset, so the text's own `<` and `&` are escaped. */
        fun bodyOf(text: String, markup: Boolean): String {
            val cut = if (text.length <= MAX_BODY) text else text.take(MAX_BODY - 1).trimEnd() + "…"
            return if (!markup) cut else cut.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        }

        /** On the session bus; null (logged) when there is no notification server. */
        fun connect(onActivate: () -> Unit, log: (String) -> Unit): FreedesktopNotifier? = try {
            FreedesktopNotifier(DbusNotificationsBus.connect(), onActivate, log)
        } catch (e: NotificationsException) {
            log("notifications: no desktop notification server (${e.message})")
            null
        }
    }
}
