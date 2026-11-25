package net.prototux.nothingeven.platform.desktop.ble

import org.bluez.Adapter1
import org.bluez.Device1
import org.bluez.GattCharacteristic1
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.interfaces.ObjectManager
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * [BluezBus] over dbus-java. Signal handlers are registered once and fanned out to listeners; the
 * connection uses a single signal thread so notifications reach the reassembler in arrival order.
 */
internal class DbusBluezBus private constructor(private val conn: DBusConnection) : BluezBus, AutoCloseable {
    private val listeners = CopyOnWriteArrayList<BusListener>()
    private val proxies = ConcurrentHashMap<Pair<String, Class<*>>, DBusInterface>()
    private val handlers: List<AutoCloseable> = dbusCall { registerHandlers() }

    override fun managedObjects(): ObjectTree = dbusCall {
        remote("/", ObjectManager::class.java).GetManagedObjects()
            .entries.associate { (path, ifaces) -> path.path to ifaces.mapValues { (_, props) -> unwrapProps(props) } }
    }

    override fun properties(path: String, iface: String): Props = dbusCall {
        unwrapProps(remote(path, Properties::class.java).GetAll(iface))
    }

    override fun setLeDiscoveryFilter(adapter: String) = dbusCall {
        remote(adapter, Adapter1::class.java).SetDiscoveryFilter(mapOf("Transport" to Variant("le")))
    }

    override fun startDiscovery(adapter: String) = dbusCall { remote(adapter, Adapter1::class.java).StartDiscovery() }
    override fun stopDiscovery(adapter: String) = dbusCall { remote(adapter, Adapter1::class.java).StopDiscovery() }

    override fun connect(device: String) = dbusCall { remote(device, Device1::class.java).Connect() }
    override fun disconnect(device: String) = dbusCall { remote(device, Device1::class.java).Disconnect() }

    override fun startNotify(characteristic: String) =
        dbusCall { remote(characteristic, GattCharacteristic1::class.java).StartNotify() }

    override fun writeValue(characteristic: String, data: ByteArray, withResponse: Boolean) = dbusCall {
        val type = if (withResponse) "request" else "command"
        remote(characteristic, GattCharacteristic1::class.java).WriteValue(data, mapOf("type" to Variant(type)))
    }

    override fun readValue(characteristic: String): ByteArray = dbusCall {
        remote(characteristic, GattCharacteristic1::class.java).ReadValue(emptyMap())
    }

    override fun subscribe(listener: BusListener): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    override fun close() {
        for (h in handlers) {
            try {
                h.close()
            } catch (e: Exception) {
                log.log(System.Logger.Level.DEBUG, "removing a signal handler failed: ${e.message}")
            }
        }
        conn.close()
    }

    private fun registerHandlers(): List<AutoCloseable> = listOf(
        conn.addSigHandler(
            ObjectManager.InterfacesAdded::class.java,
            DBusSigHandler<ObjectManager.InterfacesAdded> { s ->
                // getSignalSource() is the object_path argument (the added object), not the emitter "/".
                val path = s.getSignalSource().path
                if (isBluez(path)) {
                    val ifaces = s.getInterfaces().mapValues { (_, props) -> unwrapProps(props) }
                    listeners.forEach { it.interfacesAdded(path, ifaces) }
                }
            },
        ),
        conn.addSigHandler(
            ObjectManager.InterfacesRemoved::class.java,
            DBusSigHandler<ObjectManager.InterfacesRemoved> { s ->
                val path = s.getSignalSource().path
                if (isBluez(path)) listeners.forEach { it.interfacesRemoved(path, s.getInterfaces()) }
            },
        ),
        conn.addSigHandler(
            Properties.PropertiesChanged::class.java,
            DBusSigHandler<Properties.PropertiesChanged> { s ->
                val path = s.getPath()
                if (isBluez(path)) {
                    val changed = unwrapProps(s.getPropertiesChanged())
                    listeners.forEach { it.propertiesChanged(path, s.getInterfaceName(), changed) }
                }
            },
        ),
    )

    @Suppress("UNCHECKED_CAST")
    private fun <T : DBusInterface> remote(path: String, type: Class<T>): T =
        proxies.computeIfAbsent(path to type) { conn.getRemoteObject(Bluez.SERVICE, path, type) } as T

    companion object {
        private val log: System.Logger = System.getLogger("nothingeven.bluez")

        /** Opens a private system-bus connection. Needs a dbus-java transport on the runtime classpath. */
        fun system(): DbusBluezBus = dbusCall {
            val conn = DBusConnectionBuilder.forSystemBus()
                .withShared(false)
                .receivingThreadConfig().withSignalThreadCount(1).connectionConfig()
                .build()
            DbusBluezBus(conn)
        }

        private fun isBluez(path: String?): Boolean = path != null && path.startsWith("/org/bluez")
    }
}

/** Runs a dbus-java call and normalises every D-Bus failure to [BluezError]. */
internal inline fun <T> dbusCall(block: () -> T): T = try {
    block()
} catch (e: DBusExecutionException) {
    throw BluezError(e.type ?: dbusErrorName(e), e.message.orEmpty(), e)
} catch (e: DBusException) {
    throw BluezError(dbusErrorName(e), e.message.orEmpty(), e)
}

/**
 * The D-Bus error name for an exception class: bluez-dbus maps `org.bluez.Error.X` to
 * `org.bluez.exceptions.BluezXException` and dbus-java maps `org.freedesktop.DBus.Error.X` to
 * `org.freedesktop.dbus.errors.X`; anything else keeps its class name.
 */
internal fun dbusErrorName(e: Throwable): String {
    val c = e.javaClass
    return when {
        c.name.startsWith("org.bluez.exceptions.Bluez") && c.simpleName.endsWith("Exception") ->
            "org.bluez.Error." + c.simpleName.removePrefix("Bluez").removeSuffix("Exception")
        c.name.startsWith("org.freedesktop.dbus.errors.") -> "org.freedesktop.DBus.Error." + c.simpleName
        else -> c.name
    }
}

private fun unwrapProps(props: Map<String, Variant<*>>): Props = props.mapValues { (_, v) -> unwrap(v) }

/** Strips Variants and DBusPaths so the adapter logic sees plain values. */
private fun unwrap(v: Any?): Any? = when (v) {
    is Variant<*> -> unwrap(v.value)
    is DBusPath -> v.path
    is ByteArray -> v
    is List<*> -> v.map(::unwrap)
    is Array<*> -> v.map(::unwrap)
    is Map<*, *> -> v.entries.associate { (k, value) -> unwrap(k) to unwrap(value) }
    else -> v
}
