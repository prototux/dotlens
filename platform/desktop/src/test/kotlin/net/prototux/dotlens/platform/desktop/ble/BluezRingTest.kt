package net.prototux.nothingeven.platform.desktop.ble

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.GattEvent
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.R1Scan
import net.prototux.nothingeven.core.link.ReadResult
import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** The R1 as a second BlueZ link next to a lens: one central, independent sessions, events and drops. */
class BluezRingTest {
    private val lensOpts = ConnectOpts(attempts = 1, attemptTimeout = 1.seconds, notify = setOf(G2Tree.NOTIFY))
    private val ringOpts = ConnectOpts(attempts = 1, attemptTimeout = 1.seconds, notify = setOf(RingTree.NOTIFY))

    private fun CoroutineScope.record(link: GattLink, into: MutableList<GattEvent>): Job =
        launch(start = CoroutineStart.UNDISPATCHED) { link.events.collect { into += it } }

    private suspend fun settle() = repeat(3) { yield() }

    @Test
    fun theRingIsASecondLinkWhoseDropLeavesTheLensUp() = runBlocking<Unit> {
        val bus = G2Tree.full().also(RingTree::add)
        val central = BluezCentral(bus, io = EmptyCoroutineContext)
        val lens = central.link(G2Tree.ADDR)
        val ring = central.link(RingTree.ADDR)
        assertNotSame(lens, ring)
        val lensEvents = mutableListOf<GattEvent>()
        val ringEvents = mutableListOf<GattEvent>()
        val jobs = listOf(record(lens, lensEvents), record(ring, ringEvents))

        assertEquals(ConnectResult.Connected(247), lens.connect(lensOpts))
        assertEquals(ConnectResult.Connected(247), ring.connect(ringOpts))
        assertTrue("startNotify ${RingTree.NOTIFY_PATH}" in bus.calls)

        bus.changed(RingTree.NOTIFY_PATH, Bluez.GATT_CHAR, mapOf("Value" to byteArrayOf(0x01, 0x02)))
        settle()
        assertEquals(GattEvent.Notify(RingTree.NOTIFY, byteArrayOf(0x01, 0x02)), ringEvents.last())
        assertTrue(lensEvents.none { it is GattEvent.Notify }, "ring notifications stay on the ring link")

        // The ring sleeps or another central takes it (RING.md): only its own link ends.
        bus.changed(RingTree.DEVICE, Bluez.DEVICE, mapOf("ServicesResolved" to false, "Connected" to false))
        settle()
        assertIs<GattEvent.Disconnected>(ringEvents.last())
        assertTrue(lensEvents.none { it is GattEvent.Disconnected })
        assertEquals(WriteStatus.NotConnected, ring.write(RingTree.WRITE, byteArrayOf(1), WriteMode.WithResponse))
        assertEquals(WriteStatus.Ok, lens.write(G2Tree.WRITE, byteArrayOf(1), WriteMode.WithoutResponse))
        jobs.forEach(Job::cancel)
    }

    @Test
    fun theRingsBatteryIsAGattReadAndFailuresAreStatuses() = runBlocking<Unit> {
        val bus = G2Tree.full().also(RingTree::add).also(RingTree::addBattery)
        val ring = BluezCentral(bus, io = EmptyCoroutineContext).link(RingTree.ADDR)
        assertEquals(ReadResult.Failed(WriteStatus.NotConnected), ring.read(RingTree.BATTERY), "not connected yet")

        assertEquals(ConnectResult.Connected(247), ring.connect(ringOpts))
        bus.values[RingTree.BATTERY_PATH] = byteArrayOf(87)
        assertEquals(ReadResult.Value(byteArrayOf(87)), ring.read(RingTree.BATTERY))
        assertTrue("readValue ${RingTree.BATTERY_PATH}" in bus.calls)

        bus.values.clear()
        val denied = assertIs<WriteStatus.Failed>(assertIs<ReadResult.Failed>(ring.read(RingTree.BATTERY)).status)
        assertTrue(Bluez.ERR_NOT_PERMITTED in denied.detail)
        bus.fail("readValue", BluezError(Bluez.ERR_FAILED, "Not connected"))
        assertEquals(ReadResult.Failed(WriteStatus.NotConnected), ring.read(RingTree.BATTERY))
        assertEquals(ReadResult.Failed(WriteStatus.UnknownCharacteristic(G2Tree.WRITE)), ring.read(G2Tree.WRITE))
    }

    @Test
    fun anR1ScanFindsTheRingAndNotTheLenses() = runBlocking<Unit> {
        val bus = G2Tree.full().also(RingTree::add)
        val found = withTimeout(1.seconds) { BluezCentral(bus, io = EmptyCoroutineContext).scan(R1Scan.FILTER).first() }
        assertEquals(RingTree.ADDR, found.addr)
    }
}

/** An R1 next to [G2Tree]'s lens on the same adapter; GATT from `RING.md`, the advert name inferred (v1). */
internal object RingTree {
    val ADDR = BdAddr.of("02:00:00:B2:CD:60")
    const val DEVICE = "${G2Tree.ADAPTER}/dev_02_00_00_B2_CD_60"
    const val SERVICE = "$DEVICE/service0010"
    const val WRITE_PATH = "$SERVICE/char0011"
    const val NOTIFY_PATH = "$SERVICE/char0013"

    private val SVC: Uuid = Uuid.parse("bae80001-4f05-4503-8e65-3af1f7329d1f")
    val WRITE = CharId(SVC, Uuid.parse("bae80012-4f05-4503-8e65-3af1f7329d1f"))
    val NOTIFY = CharId(SVC, Uuid.parse("bae80013-4f05-4503-8e65-3af1f7329d1f"))

    private val BATTERY_SVC: Uuid = Uuid.parse("0000180f-0000-1000-8000-00805f9b34fb")
    val BATTERY = CharId(BATTERY_SVC, Uuid.parse("00002a19-0000-1000-8000-00805f9b34fb"))
    const val BATTERY_SERVICE = "$DEVICE/service0020"
    const val BATTERY_PATH = "$BATTERY_SERVICE/char0021"

    /** The standard Battery service (`RING.md`), read rather than notified. */
    fun addBattery(bus: FakeBluezBus) {
        bus.put(BATTERY_SERVICE, Bluez.GATT_SERVICE, mapOf("UUID" to BATTERY_SVC.toString(), "Device" to DEVICE))
        bus.put(BATTERY_PATH, Bluez.GATT_CHAR, mapOf("UUID" to BATTERY.characteristic.toString(), "Service" to BATTERY_SERVICE, "MTU" to 247))
    }

    fun add(bus: FakeBluezBus) {
        bus.put(
            DEVICE,
            Bluez.DEVICE,
            mapOf("Address" to ADDR.value, "Name" to "Even R1_6A2F", "Connected" to false, "ServicesResolved" to false, "RSSI" to (-70).toShort()),
        )
        bus.put(SERVICE, Bluez.GATT_SERVICE, mapOf("UUID" to SVC.toString(), "Device" to DEVICE))
        for ((path, ch) in listOf(WRITE_PATH to WRITE, NOTIFY_PATH to NOTIFY)) {
            bus.put(path, Bluez.GATT_CHAR, mapOf("UUID" to ch.characteristic.toString(), "Service" to SERVICE, "MTU" to 247))
        }
    }
}
