package net.prototux.dotlens.platform.desktop.ble

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import net.prototux.dotlens.core.link.ConnPriority
import net.prototux.dotlens.core.link.ConnectOpts
import net.prototux.dotlens.core.link.ConnectResult
import net.prototux.dotlens.core.link.DisconnectReason
import net.prototux.dotlens.core.link.GattEvent
import net.prototux.dotlens.core.link.GattLink
import net.prototux.dotlens.core.link.PhyPref
import net.prototux.dotlens.core.link.TuneStatus
import net.prototux.dotlens.core.link.WriteMode
import net.prototux.dotlens.core.link.WriteStatus
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class BluezLinkTest {
    private val opts = ConnectOpts(attempts = 3, retryDelay = 1.milliseconds, attemptTimeout = 1.seconds, notify = setOf(G2Tree.NOTIFY))

    private fun linkOn(bus: FakeBluezBus) = BluezCentral(bus, io = EmptyCoroutineContext).link(G2Tree.ADDR)

    private fun CoroutineScope.record(link: GattLink, into: MutableList<GattEvent>): Job =
        launch(start = CoroutineStart.UNDISPATCHED) { link.events.collect { into += it } }

    /** Lets the event collector drain what the link emitted synchronously on this thread. */
    private suspend fun settle() = repeat(3) { yield() }

    @Test
    fun connectResolvesSubscribesAndReportsMtu() = runBlocking<Unit> {
        val bus = G2Tree.full()
        val link = linkOn(bus)
        val events = mutableListOf<GattEvent>()
        val job = record(link, events)

        assertEquals(ConnectResult.Connected(247), link.connect(opts))
        assertTrue("connect ${G2Tree.DEVICE}" in bus.calls)
        assertTrue("startNotify ${G2Tree.NOTIFY_PATH}" in bus.calls)
        settle()
        assertEquals(listOf<GattEvent>(GattEvent.Connected), events)
        job.cancel()
    }

    @Test
    fun theBusSeamCannotPair() {
        // g2cc fix 9: the adapter has no way to create an OS bond.
        assertTrue(BluezBus::class.java.methods.none { it.name.contains("pair", ignoreCase = true) })
    }

    @Test
    fun failedAttemptsAreRetriedThenReported() = runBlocking<Unit> {
        val bus = G2Tree.full()
        bus.fail("connect", BluezError(Bluez.ERR_FAILED, "le-connection-abort-by-local"), BluezError(Bluez.ERR_FAILED, "busy"))
        assertEquals(ConnectResult.Connected(247), linkOn(bus).connect(opts))
        assertEquals(3, bus.calls.count { it.startsWith("connect ") })

        val bus2 = G2Tree.full()
        bus2.fail("connect", BluezError(Bluez.ERR_FAILED, "first-failure"), BluezError(Bluez.ERR_FAILED, "second-failure"))
        val r = linkOn(bus2).connect(opts.copy(attempts = 2))
        assertIs<ConnectResult.Failed>(r)
        assertEquals(2, r.attempts)
        assertTrue("second-failure" in r.detail)
    }

    @Test
    fun servicesNeverResolvingTimesOutTheAttempt() = runBlocking<Unit> {
        val bus = G2Tree.full().apply { resolveServicesOnConnect = false }
        val r = linkOn(bus).connect(opts.copy(attempts = 1, attemptTimeout = 50.milliseconds))
        assertIs<ConnectResult.Failed>(r)
        assertTrue("disconnect ${G2Tree.DEVICE}" in bus.calls, "a timed-out attempt must not leave BlueZ half-connected")
    }

    @Test
    fun missingCharacteristicIsReportedWithoutRetry() = runBlocking<Unit> {
        val bus = G2Tree.full()
        bus.tree.remove(G2Tree.NOTIFY_PATH)
        assertEquals(ConnectResult.MissingCharacteristics(setOf(G2Tree.NOTIFY)), linkOn(bus).connect(opts))
        assertEquals(1, bus.calls.count { it.startsWith("connect ") })
        assertTrue("disconnect ${G2Tree.DEVICE}" in bus.calls)
    }

    @Test
    fun adapterOffOrAbsentIsAdapterUnavailable() = runBlocking<Unit> {
        val off = FakeBluezBus().also { G2Tree.adapter(it, powered = false) }
        assertIs<ConnectResult.AdapterUnavailable>(linkOn(off).connect(opts))
        assertIs<ConnectResult.AdapterUnavailable>(linkOn(FakeBluezBus()).connect(opts))
    }

    @Test
    fun unknownDeviceIsFoundByDiscoveryFirst() = runBlocking<Unit> {
        val bus = FakeBluezBus()
        G2Tree.adapter(bus)
        G2Tree.gatt(bus)
        bus.onStartDiscovery = { bus.added(G2Tree.DEVICE, Bluez.DEVICE, G2Tree.deviceProps()) }
        assertEquals(ConnectResult.Connected(247), linkOn(bus).connect(opts))
        assertEquals(1, bus.calls.count { it.startsWith("stopDiscovery") })
    }

    @Test
    fun aDropDuringSetupFailsTheAttemptInsteadOfLeavingADeadSession() = runBlocking<Unit> {
        val bus = G2Tree.full()
        bus.onStartNotify = {
            bus.onStartNotify = {}
            bus.changed(G2Tree.DEVICE, Bluez.DEVICE, mapOf("ServicesResolved" to false, "Connected" to false))
        }
        val link = linkOn(bus)
        assertIs<ConnectResult.Failed>(link.connect(opts.copy(attempts = 1)))
        assertEquals(null, link.requestMtu(247), "no session, so no MTU to report")
        assertEquals(ConnectResult.Connected(247), link.connect(opts), "and the next connect starts afresh")
    }

    @Test
    fun missingMtuPropertyReportsTheAttDefault() = runBlocking<Unit> {
        // Fail loud (g2cc fix 1): v1 assumed 247 here.
        assertEquals(ConnectResult.Connected(ATT_DEFAULT_MTU), linkOn(G2Tree.full(mtu = null)).connect(opts))
    }

    @Test
    fun writesReturnStatusAndNeverDropTheLink() = runBlocking<Unit> {
        val bus = G2Tree.full()
        val link = linkOn(bus)
        assertEquals(WriteStatus.NotConnected, link.write(G2Tree.WRITE, byteArrayOf(1), WriteMode.WithoutResponse))
        link.connect(opts)
        val events = mutableListOf<GattEvent>()
        val job = record(link, events)

        assertEquals(WriteStatus.Ok, link.write(G2Tree.WRITE, ByteArray(244), WriteMode.WithoutResponse))
        assertEquals("writeValue ${G2Tree.WRITE_PATH} 244 command", bus.calls.last())
        assertEquals(WriteStatus.TooLong(245, 244), link.write(G2Tree.WRITE, ByteArray(245), WriteMode.WithoutResponse))
        assertEquals(WriteStatus.Ok, link.write(G2Tree.WRITE, ByteArray(400), WriteMode.WithResponse))
        assertEquals("writeValue ${G2Tree.WRITE_PATH} 400 request", bus.calls.last())

        val unknown = G2Tree.WRITE.copy(characteristic = G2Tree.SVC)
        assertEquals(WriteStatus.UnknownCharacteristic(unknown), link.write(unknown, byteArrayOf(1), WriteMode.WithoutResponse))

        bus.fail("writeValue", BluezError(Bluez.ERR_FAILED, "Operation failed with ATT error: 0x0e"))
        assertIs<WriteStatus.Failed>(link.write(G2Tree.WRITE, byteArrayOf(1), WriteMode.WithoutResponse))
        assertEquals(WriteStatus.Ok, link.write(G2Tree.WRITE, byteArrayOf(1), WriteMode.WithoutResponse))
        settle()
        assertTrue(events.none { it is GattEvent.Disconnected }, "fix 5: a failed write is not link loss")
        job.cancel()
    }

    @Test
    fun linkLossIsReportedExactlyOnce() = runBlocking<Unit> {
        val bus = G2Tree.full()
        val link = linkOn(bus)
        link.connect(opts)
        val events = mutableListOf<GattEvent>()
        val job = record(link, events)

        bus.changed(G2Tree.DEVICE, Bluez.DEVICE, mapOf("Connected" to false))
        bus.removed(G2Tree.DEVICE, Bluez.DEVICE)
        settle()
        assertEquals(
            listOf<GattEvent>(GattEvent.Disconnected(DisconnectReason(null, byLocal = false, detail = "BlueZ reported Connected=false"))),
            events,
        )
        assertEquals(WriteStatus.NotConnected, link.write(G2Tree.WRITE, byteArrayOf(1), WriteMode.WithoutResponse))
        job.cancel()
    }

    @Test
    fun localDisconnectIsMarkedByLocal() = runBlocking<Unit> {
        val bus = G2Tree.full()
        val link = linkOn(bus)
        link.connect(opts)
        val events = mutableListOf<GattEvent>()
        val job = record(link, events)

        link.disconnect()
        settle()
        val lost = events.single()
        assertIs<GattEvent.Disconnected>(lost)
        assertTrue(lost.reason.byLocal)
        job.cancel()
    }

    @Test
    fun aLocalDisconnectEndsTheSessionBeforeBluezSignalsIt() = runBlocking<Unit> {
        val bus = G2Tree.full()
        bus.signalOnDisconnect = false
        val link = linkOn(bus)
        link.connect(opts)
        val events = mutableListOf<GattEvent>()
        val job = record(link, events)

        link.disconnect()
        settle()
        assertEquals(WriteStatus.NotConnected, link.write(G2Tree.WRITE, byteArrayOf(1), WriteMode.WithoutResponse))
        bus.calls.clear()
        assertEquals(ConnectResult.Connected(247), link.connect(opts))
        assertTrue("connect ${G2Tree.DEVICE}" in bus.calls, "a reconnect must not reuse the session being torn down")
        settle()
        val lost = assertIs<GattEvent.Disconnected>(events.first())
        assertTrue(lost.reason.byLocal)
        assertEquals(listOf<GattEvent>(lost, GattEvent.Connected), events)
        job.cancel()
    }

    @Test
    fun notificationsOnlyFromSubscribedCharacteristics() = runBlocking<Unit> {
        val bus = G2Tree.full()
        val link = linkOn(bus)
        link.connect(opts)
        val events = mutableListOf<GattEvent>()
        val job = record(link, events)

        bus.changed(G2Tree.NOTIFY_PATH, Bluez.GATT_CHAR, mapOf("Value" to byteArrayOf(0xAA.toByte(), 1)))
        bus.changed(G2Tree.DISPLAY_PATH, Bluez.GATT_CHAR, mapOf("Value" to byteArrayOf(2)))
        bus.changed(G2Tree.NOTIFY_PATH, Bluez.GATT_CHAR, mapOf("MTU" to 512))
        settle()
        assertEquals(
            listOf(GattEvent.Notify(G2Tree.NOTIFY, byteArrayOf(0xAA.toByte(), 1)), GattEvent.MtuChanged(512)),
            events,
        )
        job.cancel()
    }

    @Test
    fun mtuIsReportedAndTuningIsUnsupported() = runBlocking<Unit> {
        val bus = G2Tree.full()
        val link = linkOn(bus)
        link.connect(opts)
        assertEquals(247, link.requestMtu(512))
        assertEquals(TuneStatus.Unsupported, link.tune(ConnPriority.Balanced, PhyPref.Le2M))
    }
}
