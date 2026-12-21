package net.prototux.dotlens.platform.desktop.ble

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.runInterruptible
import java.lang.System.Logger.Level
import kotlin.coroutines.CoroutineContext

/** Bluetooth cannot be used: BlueZ unreachable, no adapter, adapter off, or discovery refused. */
class BluetoothUnavailableException(val detail: String, cause: Throwable? = null) : IllegalStateException(detail, cause)

/** One device signal seen during discovery: the properties that arrived, or the object's removal. */
internal data class DeviceUpdate(val path: String, val props: Props, val removed: Boolean = false)

internal sealed interface AdapterLookup {
    data class Found(val path: String) : AdapterLookup
    data class Unavailable(val detail: String) : AdapterLookup
}

/** Picks the adapter: [name] (e.g. `hci1`) when given, else the first one BlueZ lists. Blocking. */
internal class Adapters(private val bus: BluezBus, private val name: String?) {
    fun resolve(): AdapterLookup {
        val tree = try {
            bus.managedObjects()
        } catch (e: BluezError) {
            return AdapterLookup.Unavailable("BlueZ not reachable: ${e.message}")
        }
        val adapters = tree.filterValues { Bluez.ADAPTER in it }.toSortedMap()
        val path = adapters.keys.firstOrNull { name == null || it.endsWith("/$name") }
            ?: return AdapterLookup.Unavailable(if (name == null) "no Bluetooth adapter" else "no adapter named $name")
        if (adapters.getValue(path).getValue(Bluez.ADAPTER).bool("Powered") != true) {
            return AdapterLookup.Unavailable("adapter $path is powered off")
        }
        return AdapterLookup.Found(path)
    }
}

/**
 * Shares BlueZ discovery between the scans and connects of this process. BlueZ keeps one discovery
 * session per D-Bus client, so the first user starts it and the last one stops it; otherwise one flow
 * ending would stop discovery under another.
 */
internal class Discovery(private val bus: BluezBus, private val io: CoroutineContext) {
    private val users = HashMap<String, Int>()

    /**
     * Cold flow of device updates on [adapter]: first every device BlueZ already knows, then live signals.
     * Fails with [BluetoothUnavailableException] when discovery cannot start.
     */
    fun updates(adapter: String): Flow<DeviceUpdate> = callbackFlow {
        // The channel is unbounded (see buffer below), so trySend only fails once the flow is closed,
        // when dropping the update is correct.
        val subscription = bus.subscribe(object : BusListener {
            override fun interfacesAdded(path: String, interfaces: Map<String, Props>) {
                interfaces[Bluez.DEVICE]?.let { trySend(DeviceUpdate(path, it)) }
            }

            override fun propertiesChanged(path: String, iface: String, changed: Props) {
                if (iface == Bluez.DEVICE) trySend(DeviceUpdate(path, changed))
            }

            override fun interfacesRemoved(path: String, interfaces: List<String>) {
                if (Bluez.DEVICE in interfaces) trySend(DeviceUpdate(path, emptyMap(), removed = true))
            }
        })
        // Set by [io] before runInterruptible returns or throws, so a cancelled start is undone as well.
        var acquired = false
        try {
            runInterruptible(io) {
                for ((path, ifaces) in bus.managedObjects()) ifaces[Bluez.DEVICE]?.let { trySend(DeviceUpdate(path, it)) }
                acquire(adapter)
                acquired = true
            }
            awaitClose()
        } catch (e: BluezError) {
            throw BluetoothUnavailableException("discovery on $adapter failed: ${e.message}", e)
        } finally {
            subscription.close()
            if (acquired) release(adapter)
        }
    }.buffer(Channel.UNLIMITED)

    @Synchronized
    private fun acquire(adapter: String) {
        val n = users.getOrDefault(adapter, 0)
        if (n == 0) {
            bus.setLeDiscoveryFilter(adapter)
            try {
                bus.startDiscovery(adapter)
            } catch (e: BluezError) {
                // InProgress: this client is already discovering (e.g. a previous stop failed); keep using it.
                if (e.name != Bluez.ERR_IN_PROGRESS) throw e
            }
        }
        users[adapter] = n + 1
    }

    @Synchronized
    private fun release(adapter: String) {
        val n = users.getOrDefault(adapter, 0) - 1
        if (n > 0) {
            users[adapter] = n
            return
        }
        users.remove(adapter)
        try {
            bus.stopDiscovery(adapter)
        } catch (e: BluezError) {
            log.log(Level.WARNING, "StopDiscovery on $adapter failed: ${e.message}")
        }
    }

    private companion object {
        val log: System.Logger = System.getLogger("dotlens.bluez")
    }
}
