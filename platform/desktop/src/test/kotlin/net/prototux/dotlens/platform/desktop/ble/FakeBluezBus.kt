package net.prototux.dotlens.platform.desktop.ble

import java.util.concurrent.CopyOnWriteArrayList

/**
 * In-memory BlueZ: an object tree, a call log, scripted failures, and signals delivered synchronously.
 * [connect] behaves like bluetoothd: it flips Connected, then ServicesResolved, as signals.
 */
internal class FakeBluezBus : BluezBus {
    val tree = LinkedHashMap<String, MutableMap<String, Props>>()
    val calls = CopyOnWriteArrayList<String>()
    private val listeners = CopyOnWriteArrayList<BusListener>()

    /** Errors thrown by successive calls of a method name; consumed in order. */
    val failures = HashMap<String, ArrayDeque<BluezError>>()
    var onStartDiscovery: () -> Unit = {}
    var resolveServicesOnConnect = true

    /** False models bluetoothd emitting Connected=false only after the Disconnect reply (its idle-time signals). */
    var signalOnDisconnect = true

    fun fail(method: String, vararg errors: BluezError) {
        failures.getOrPut(method) { ArrayDeque() }.addAll(errors)
    }

    fun put(path: String, iface: String, props: Props) {
        tree.getOrPut(path) { LinkedHashMap() }[iface] = props
    }

    fun added(path: String, iface: String, props: Props) {
        put(path, iface, props)
        listeners.forEach { it.interfacesAdded(path, mapOf(iface to props)) }
    }

    fun changed(path: String, iface: String, props: Props) {
        tree[path]?.let { ifaces -> ifaces[iface] = ifaces[iface].orEmpty() + props }
        listeners.forEach { it.propertiesChanged(path, iface, props) }
    }

    fun removed(path: String, iface: String) {
        tree[path]?.remove(iface)
        listeners.forEach { it.interfacesRemoved(path, listOf(iface)) }
    }

    private fun record(call: String) {
        calls += call
        failures[call.substringBefore(' ')]?.removeFirstOrNull()?.let { throw it }
    }

    override fun managedObjects(): ObjectTree {
        record("managedObjects")
        return tree.mapValues { (_, v) -> v.toMap() }
    }

    override fun properties(path: String, iface: String): Props {
        record("properties $path")
        return tree[path]?.get(iface) ?: throw BluezError(Bluez.ERR_UNKNOWN_OBJECT, path)
    }

    override fun setLeDiscoveryFilter(adapter: String) = record("setLeDiscoveryFilter $adapter")

    override fun startDiscovery(adapter: String) {
        record("startDiscovery $adapter")
        onStartDiscovery()
    }

    override fun stopDiscovery(adapter: String) = record("stopDiscovery $adapter")

    override fun connect(device: String) {
        record("connect $device")
        changed(device, Bluez.DEVICE, mapOf("Connected" to true))
        if (resolveServicesOnConnect) changed(device, Bluez.DEVICE, mapOf("ServicesResolved" to true))
    }

    override fun disconnect(device: String) {
        record("disconnect $device")
        if (signalOnDisconnect && tree[device]?.get(Bluez.DEVICE)?.bool("Connected") == true) {
            changed(device, Bluez.DEVICE, mapOf("ServicesResolved" to false, "Connected" to false))
        }
    }

    var onStartNotify: () -> Unit = {}

    override fun startNotify(characteristic: String) {
        record("startNotify $characteristic")
        onStartNotify()
    }

    override fun writeValue(characteristic: String, data: ByteArray, withResponse: Boolean) =
        record("writeValue $characteristic ${data.size} ${if (withResponse) "request" else "command"}")

    /** `ReadValue` answers by characteristic path; a missing one fails like bluetoothd for an unreadable value. */
    val values = HashMap<String, ByteArray>()

    override fun readValue(characteristic: String): ByteArray {
        record("readValue $characteristic")
        return values[characteristic] ?: throw BluezError(Bluez.ERR_NOT_PERMITTED, "Read not permitted")
    }

    override fun subscribe(listener: BusListener): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    fun listenerCount(): Int = listeners.size
}
