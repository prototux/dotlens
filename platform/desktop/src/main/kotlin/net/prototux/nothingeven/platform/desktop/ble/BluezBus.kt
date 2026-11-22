package net.prototux.nothingeven.platform.desktop.ble

/** D-Bus property values with every `Variant` already unwrapped (String, Boolean, Short, List<String>, ByteArray...). */
internal typealias Props = Map<String, Any?>

/** `GetManagedObjects` result: object path -> interface name -> properties. */
internal typealias ObjectTree = Map<String, Map<String, Props>>

internal object Bluez {
    const val SERVICE = "org.bluez"
    const val ADAPTER = "org.bluez.Adapter1"
    const val DEVICE = "org.bluez.Device1"
    const val GATT_SERVICE = "org.bluez.GattService1"
    const val GATT_CHAR = "org.bluez.GattCharacteristic1"

    const val ERR_FAILED = "org.bluez.Error.Failed"
    const val ERR_IN_PROGRESS = "org.bluez.Error.InProgress"
    const val ERR_ALREADY_CONNECTED = "org.bluez.Error.AlreadyConnected"
    const val ERR_NOT_CONNECTED = "org.bluez.Error.NotConnected"
    const val ERR_INVALID_LENGTH = "org.bluez.Error.InvalidValueLength"
    const val ERR_NOT_PERMITTED = "org.bluez.Error.NotPermitted"
    const val ERR_UNKNOWN_OBJECT = "org.freedesktop.DBus.Error.UnknownObject"
}

/** A failed bus call, normalised to its D-Bus error name (e.g. `org.bluez.Error.Failed`) and message. */
internal class BluezError(val name: String, val detail: String, cause: Throwable? = null) :
    Exception("$name: $detail", cause)

/** Bus signals the adapter needs. Called on the bus's single signal thread, in arrival order. */
internal interface BusListener {
    fun interfacesAdded(path: String, interfaces: Map<String, Props>) {}
    fun interfacesRemoved(path: String, interfaces: List<String>) {}
    fun propertiesChanged(path: String, iface: String, changed: Props) {}
}

/**
 * The BlueZ calls the adapter makes, as a small seam so the connect, scan and write logic is unit-tested
 * with a fake. Every method blocks and throws [BluezError] on failure.
 *
 * There is deliberately no `Pair()` here: the G2 authenticates at the application level and must never be
 * bonded by the OS (g2cc fix 9).
 */
internal interface BluezBus {
    fun managedObjects(): ObjectTree
    fun properties(path: String, iface: String): Props

    /** Restricts discovery on [adapter] to LE; name and service filtering happens in the adapter. */
    fun setLeDiscoveryFilter(adapter: String)
    fun startDiscovery(adapter: String)
    fun stopDiscovery(adapter: String)

    fun connect(device: String)
    fun disconnect(device: String)

    fun startNotify(characteristic: String)

    /** `WriteValue` with option `type` = `request` (acknowledged) or `command` (without response). */
    fun writeValue(characteristic: String, data: ByteArray, withResponse: Boolean)

    /** `ReadValue` with no options (offset 0; BlueZ does the long read). */
    fun readValue(characteristic: String): ByteArray

    /** Adds [listener] until the returned handle is closed. */
    fun subscribe(listener: BusListener): AutoCloseable
}
