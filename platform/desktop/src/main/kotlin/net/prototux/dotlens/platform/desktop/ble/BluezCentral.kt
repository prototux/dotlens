package net.prototux.nothingeven.platform.desktop.ble

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runInterruptible
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.ScanFilter
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

/**
 * [BleCentral] over BlueZ (org.bluez on the system D-Bus). Never pairs or bonds (g2cc fix 9): the G2
 * authenticates at the application level and the PairingStore remembers its addresses.
 *
 * [scan] fails with [BluetoothUnavailableException] when BlueZ, the adapter or discovery is unavailable.
 */
class BluezCentral internal constructor(
    private val bus: BluezBus,
    adapterName: String? = null,
    private val io: CoroutineContext = Dispatchers.IO,
    private val onClose: () -> Unit = {},
) : BleCentral, AutoCloseable {
    private val adapters = Adapters(bus, adapterName)
    private val discovery = Discovery(bus, io)
    private val links = ConcurrentHashMap<BdAddr, BluezLink>()

    override fun scan(filter: ScanFilter): Flow<Advert> = flow {
        val adapter = when (val a = runInterruptible(io) { adapters.resolve() }) {
            is AdapterLookup.Found -> a.path
            is AdapterLookup.Unavailable -> throw BluetoothUnavailableException(a.detail)
        }
        val tracker = AdvertTracker(filter, adapter)
        discovery.updates(adapter).collect { update -> tracker.offer(update)?.let { emit(it) } }
    }

    /** The same handle is returned for the same address, so its event flow stays continuous across reconnects. */
    override fun link(addr: BdAddr): GattLink =
        links.computeIfAbsent(addr) { BluezLink(it, bus, adapters, discovery, io) }

    /** Stops listening for every link's signals and closes the bus connection; links are not disconnected. */
    override fun close() {
        links.values.forEach(BluezLink::close)
        links.clear()
        onClose()
    }

    companion object {
        /**
         * Connects to the system bus. [adapterName] picks e.g. `hci1`; null uses the first adapter.
         * Throws [BluetoothUnavailableException] when the bus cannot be reached.
         */
        fun system(adapterName: String? = null): BluezCentral {
            val bus = try {
                DbusBluezBus.system()
            } catch (e: BluezError) {
                throw BluetoothUnavailableException("cannot reach the system D-Bus: ${e.message}", e)
            }
            return BluezCentral(bus, adapterName, onClose = bus::close)
        }
    }
}
