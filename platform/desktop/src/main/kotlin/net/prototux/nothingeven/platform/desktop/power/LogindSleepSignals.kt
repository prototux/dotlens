package net.prototux.nothingeven.platform.desktop.power

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.interfaces.DBusSigHandler

/**
 * logind's PrepareForSleep on its own system-bus connection, closed when collection ends: true before a
 * suspend, false after the resume. Fails with [InhibitException] when the bus or logind is unavailable.
 */
internal fun logindPrepareForSleep(): Flow<Boolean> = callbackFlow {
    val conn = try {
        DBusConnectionBuilder.forSystemBus().withShared(false).build()
    } catch (e: DBusException) {
        throw InhibitException("system bus unavailable for PrepareForSleep: ${e.message}", e)
    }
    val handler = try {
        conn.addSigHandler(
            Login1Manager.PrepareForSleep::class.java,
            DBusSigHandler<Login1Manager.PrepareForSleep> { s -> trySend(s.start) },
        )
    } catch (e: DBusException) {
        conn.close()
        throw InhibitException("subscribing to PrepareForSleep failed: ${e.message}", e)
    }
    awaitClose {
        handler.close()
        conn.close()
    }
}
