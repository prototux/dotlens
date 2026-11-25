package net.prototux.nothingeven.platform.desktop.power

import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.spi.message.ISocketProvider
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.IOException
import java.util.ServiceConfigurationError
import java.util.ServiceLoader
import org.freedesktop.dbus.FileDescriptor as DbusFd

@DBusInterfaceName("org.freedesktop.login1.Manager")
internal interface Login1Manager : DBusInterface {
    @Suppress("FunctionName")
    fun Inhibit(what: String, who: String, why: String, mode: String): DbusFd

    /**
     * `PrepareForSleep(b start)`: true just before a suspend, false after the resume (org.freedesktop.login1(5)).
     * dbus-java maps the signal by this class name and the constructor's argument types; unverified on a real bus.
     */
    class PrepareForSleep(path: String, val start: Boolean) : DBusSignal(path, start)
}

/**
 * logind `Inhibit()`: the lock lives as long as the returned file descriptor stays open, and logind drops it
 * by itself if the process dies. Receiving the fd needs a dbus-java transport with fd passing
 * (dbus-java-transport-junixsocket); unverified on this machine.
 */
internal object LogindInhibit {
    const val LOGIND = "org.freedesktop.login1"
    const val LOGIND_PATH = "/org/freedesktop/login1"

    fun take(what: String, who: String, why: String, mode: String): AutoCloseable {
        val fd = try {
            DBusConnectionBuilder.forSystemBus().withShared(false).build().use { conn ->
                conn.getRemoteObject(LOGIND, LOGIND_PATH, Login1Manager::class.java).Inhibit(what, who, why, mode)
            }
        } catch (e: DBusException) {
            throw InhibitException("logind Inhibit($what, $mode) failed: ${e.message}", e)
        } catch (e: DBusExecutionException) {
            throw InhibitException("logind Inhibit($what, $mode) failed: ${e.type}: ${e.message}", e)
        } catch (e: IOException) {
            throw InhibitException("closing the logind connection failed: ${e.message}", e)
        }
        val raw = fd.intFileDescriptor
        val javaFd = toJavaFd(raw)
        if (javaFd == null) log.log(System.Logger.Level.WARNING, "inhibitor fd $raw cannot be closed early; held until exit")
        return AutoCloseable {
            // Without a java.io.FileDescriptor the lock cannot be dropped early; it ends with the process.
            val target = javaFd ?: throw InhibitException("no dbus-java socket provider can close fd $raw; lock held until exit")
            try {
                FileInputStream(target).close()
            } catch (e: IOException) {
                throw InhibitException("closing inhibitor fd $raw failed: ${e.message}", e)
            }
        }
    }

    /** dbus-java converts raw fds through its transport's socket provider, loaded the same way it loads it. */
    private fun toJavaFd(raw: Int): FileDescriptor? = try {
        ServiceLoader.load(ISocketProvider::class.java).firstNotNullOfOrNull { it.createFileDescriptor(raw).orElse(null) }
    } catch (e: ServiceConfigurationError) {
        log.log(System.Logger.Level.WARNING, "loading socket providers failed: ${e.message}")
        null
    }

    private val log: System.Logger = System.getLogger("nothingeven.power")
}
