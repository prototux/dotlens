package net.prototux.dotlens.platform.desktop.ble

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import net.prototux.dotlens.core.link.Advert
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.ScanFilter
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.milliseconds

class BluezScanTest {
    private val g2 = ScanFilter(namePrefixes = setOf("Even G2"))
    private val left = "${G2Tree.ADAPTER}/dev_02_00_00_B2_CD_51"
    private val leftAddr = BdAddr.of("02:00:00:B2:CD:51")

    private fun central(bus: FakeBluezBus) = BluezCentral(bus, io = EmptyCoroutineContext)

    private suspend fun collectFor(central: BluezCentral, filter: ScanFilter): List<Advert> {
        val found = mutableListOf<Advert>()
        withTimeoutOrNull(100.milliseconds) { central.scan(filter).collect { found += it } }
        return found
    }

    @Test
    fun racingSignalsForOneAddressYieldOneAdvert() = runBlocking<Unit> {
        // g2cc fix 18: InterfacesAdded, a late name, RSSI updates and a re-add all describe one lens.
        val bus = FakeBluezBus().also(G2Tree::adapter)
        bus.onStartDiscovery = {
            bus.added(G2Tree.DEVICE, Bluez.DEVICE, mapOf("Address" to G2Tree.ADDR.value, "RSSI" to (-70).toShort()))
            bus.changed(G2Tree.DEVICE, Bluez.DEVICE, mapOf("Name" to "Even G2_32_R_ABC"))
            bus.changed(G2Tree.DEVICE, Bluez.DEVICE, mapOf("RSSI" to (-65).toShort()))
            bus.added(G2Tree.DEVICE, Bluez.DEVICE, G2Tree.deviceProps(rssi = -60))
            bus.added(left, Bluez.DEVICE, mapOf("Address" to leftAddr.value, "Name" to "Even G2_32_L_ABC", "RSSI" to (-62).toShort()))
            bus.added("${G2Tree.ADAPTER}/dev_11_22_33_44_55_66", Bluez.DEVICE, mapOf("Address" to "11:22:33:44:55:66", "Name" to "Speaker", "RSSI" to (-40).toShort()))
        }
        val found = collectFor(central(bus), g2)
        assertEquals(
            listOf(Advert(G2Tree.ADDR, "Even G2_32_R_ABC", -70), Advert(leftAddr, "Even G2_32_L_ABC", -62)),
            found,
        )
    }

    @Test
    fun staleCachedDeviceIsNotReported() = runBlocking<Unit> {
        val bus = FakeBluezBus().also(G2Tree::adapter)
        bus.put(G2Tree.DEVICE, Bluez.DEVICE, G2Tree.deviceProps(rssi = null))
        assertEquals(emptyList(), collectFor(central(bus), g2))

        bus.put(G2Tree.DEVICE, Bluez.DEVICE, G2Tree.deviceProps(rssi = -50))
        assertEquals(listOf(G2Tree.ADDR), collectFor(central(bus), g2).map { it.addr })
    }

    @Test
    fun firstMatchStopsDiscoveryOnce() = runBlocking<Unit> {
        val bus = FakeBluezBus().also(G2Tree::adapter)
        bus.onStartDiscovery = {
            bus.added(G2Tree.DEVICE, Bluez.DEVICE, G2Tree.deviceProps())
            bus.added(left, Bluez.DEVICE, mapOf("Address" to leftAddr.value, "Name" to "Even G2_32_L_ABC", "RSSI" to (-62).toShort()))
        }
        assertEquals(G2Tree.ADDR, central(bus).scan(g2).first().addr)
        assertEquals(1, bus.calls.count { it.startsWith("startDiscovery") })
        assertEquals(1, bus.calls.count { it.startsWith("stopDiscovery") })
        assertEquals(0, bus.listenerCount(), "the scan must unsubscribe")
    }

    @Test
    fun overlappingScansShareOneDiscoverySession() = runBlocking<Unit> {
        val bus = FakeBluezBus().also(G2Tree::adapter)
        val c = central(bus)
        val long = async { collectFor(c, ScanFilter(namePrefixes = setOf("R1"))) }
        repeat(5) { yield() }
        assertEquals(1, bus.calls.count { it.startsWith("startDiscovery") }, "the first scan is running")
        bus.added(G2Tree.DEVICE, Bluez.DEVICE, G2Tree.deviceProps())
        assertEquals(G2Tree.ADDR, c.scan(g2).first().addr)
        assertEquals(0, bus.calls.count { it.startsWith("stopDiscovery") }, "the other scan is still running")
        long.await()
        assertEquals(1, bus.calls.count { it.startsWith("startDiscovery") })
        assertEquals(1, bus.calls.count { it.startsWith("stopDiscovery") })
    }

    @Test
    fun aScanCancelledWhileDiscoveryStartsLeavesNothingBehind() = runBlocking<Unit> {
        val bus = FakeBluezBus().also { G2Tree.adapter(it) }
        val listeners = bus.listenerCount()
        val scan = launch(start = CoroutineStart.LAZY) { Discovery(bus, Dispatchers.IO).updates(G2Tree.ADAPTER).collect {} }
        bus.onStartDiscovery = { scan.cancel() }
        scan.start()
        scan.join()
        assertEquals(listeners, bus.listenerCount())
        assertEquals(1, bus.calls.count { it.startsWith("stopDiscovery") })
    }

    @Test
    fun refusedDiscoveryFailsTheFlow() = runBlocking<Unit> {
        val bus = FakeBluezBus().also(G2Tree::adapter)
        bus.fail("startDiscovery", BluezError("org.bluez.Error.NotReady", "Resource Not Ready"))
        assertFailsWith<BluetoothUnavailableException> { central(bus).scan(g2).first() }
        assertEquals(0, bus.listenerCount())

        assertFailsWith<BluetoothUnavailableException> { central(FakeBluezBus()).scan(g2).first() }
    }

    @Test
    fun discoveryAlreadyInProgressIsUsed() = runBlocking<Unit> {
        val bus = FakeBluezBus().also(G2Tree::adapter)
        bus.fail("startDiscovery", BluezError(Bluez.ERR_IN_PROGRESS, "Operation already in progress"))
        bus.put(G2Tree.DEVICE, Bluez.DEVICE, G2Tree.deviceProps())
        assertEquals(G2Tree.ADDR, central(bus).scan(g2).first().addr)
    }
}
