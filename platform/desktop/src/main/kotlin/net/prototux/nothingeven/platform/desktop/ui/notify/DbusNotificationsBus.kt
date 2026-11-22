package net.prototux.nothingeven.platform.desktop.ui.notify

import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

// org.freedesktop.Notifications (specifications.freedesktop.org/notification-spec 1.2). Unverified on a real bus.

@Suppress("FunctionName")
@JvmSuppressWildcards
@DBusInterfaceName("org.freedesktop.Notifications")
internal interface NotificationsApi : DBusInterface {
    fun GetCapabilities(): List<String>

    fun Notify(
        appName: String,
        replacesId: UInt32,
        appIcon: String,
        summary: String,
        body: String,
        actions: List<String>,
        hints: Map<String, Variant<*>>,
        expireTimeout: Int,
    ): UInt32

    /** `ActionInvoked(u id, s action_key)`. */
    class ActionInvoked(path: String, val id: UInt32, val actionKey: String) : DBusSignal(path, id, actionKey)
}

internal class DbusNotificationsBus private constructor(private val conn: DBusConnection) : NotificationsBus {
    private val server = conn.getRemoteObject(BUS_NAME, OBJECT_PATH, NotificationsApi::class.java)

    override fun capabilities(): List<String> = call("GetCapabilities") { server.GetCapabilities() }

    override fun notify(appName: String, replacesId: Int, summary: String, body: String, actions: List<String>): Int = call("Notify") {
        // Urgency normal (1); -1 lets the server pick how long it stays.
        val hints = mapOf<String, Variant<*>>("urgency" to Variant(NORMAL_URGENCY))
        server.Notify(appName, UInt32(replacesId.toLong() and 0xFFFF_FFFFL), "", summary, body, actions, hints, -1).toInt()
    }

    override fun onAction(onAction: (Int, String) -> Unit): AutoCloseable = call("ActionInvoked") {
        conn.addSigHandler(NotificationsApi.ActionInvoked::class.java, server) { s -> onAction(s.id.toInt(), s.actionKey) }
    }

    override fun close() = conn.close()

    private inline fun <T> call(what: String, block: () -> T): T = try {
        block()
    } catch (e: DBusExecutionException) {
        throw NotificationsException("$what: ${e.type}: ${e.message}", e)
    } catch (e: DBusException) {
        throw NotificationsException("$what: ${e.message}", e)
    }

    companion object {
        private const val BUS_NAME = "org.freedesktop.Notifications"
        private const val OBJECT_PATH = "/org/freedesktop/Notifications"
        private const val NORMAL_URGENCY: Byte = 1

        /** Connects and asks for the capabilities, so a missing server fails here, not on the first answer. */
        fun connect(): DbusNotificationsBus {
            val conn = try {
                DBusConnectionBuilder.forSessionBus().withShared(false).build()
            } catch (e: DBusException) {
                throw NotificationsException("no session bus: ${e.message}", e)
            }
            return try {
                DbusNotificationsBus(conn).also { it.capabilities() }
            } catch (e: Exception) {
                conn.close()
                throw e as? NotificationsException ?: NotificationsException("${e.message}", e)
            }
        }
    }
}
