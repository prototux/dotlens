package net.prototux.nothingeven.platform.android.ble

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.link.ConnPriority
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.GattEvent
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.Phy
import net.prototux.nothingeven.core.link.PhyPref
import net.prototux.nothingeven.core.link.TuneStatus
import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidGattLinkTest {
    private val notify = setOf(G2Chars.NOTIFY)
    private val opts = ConnectOpts(notify = notify)

    private fun link(dialer: FakeDialer) = AndroidGattLink(G2Chars.ADDR, dialer)

    private fun TestScope.record(link: GattLink): MutableList<GattEvent> {
        val events = mutableListOf<GattEvent>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { link.events.collect { events += it } }
        return events
    }

    private suspend fun connected(dialer: FakeDialer = FakeDialer(DialScript.Connect)): Pair<AndroidGattLink, FakeDialer> {
        val l = link(dialer)
        assertEquals(ConnectResult.Connected(ATT_DEFAULT_MTU), l.connect(opts))
        return l to dialer
    }

    @Test
    fun connectUsesAutoConnectDiscoversAndSubscribes() = runTest {
        val dialer = FakeDialer(DialScript.Connect)
        val l = link(dialer)
        val events = record(l)

        assertEquals(ConnectResult.Connected(ATT_DEFAULT_MTU), l.connect(opts))
        runCurrent()
        assertEquals(listOf(true), dialer.autoConnect, "fix 4: autoConnect")
        assertEquals(listOf("discover", "notify ${G2Chars.NOTIFY}"), dialer.port.calls)
        assertEquals(listOf<GattEvent>(GattEvent.Connected), events)
    }

    @Test
    fun failedAttemptsRetryTenTimesHalfASecondApart() = runTest {
        // g2cc fix 4: autoConnect + 10 x 500 ms; every failed attempt releases its client.
        val dialer = FakeDialer(DialScript.Drop(GattCodes.GATT_ERROR))
        val r = link(dialer).connect(opts)

        assertIs<ConnectResult.Failed>(r)
        assertEquals(10, r.attempts)
        assertEquals(GattCodes.GATT_ERROR, r.code)
        assertEquals(10, dialer.ports.size)
        assertTrue(dialer.ports.all { it.closed })
        assertEquals(9 * 500L, currentTime)
    }

    @Test
    fun aBodyBlockShorterThanTheRetryWindowStillConnects() = runTest {
        val drop = DialScript.Drop(GattCodes.HCI_FAILED_TO_ESTABLISH)
        val dialer = FakeDialer(drop, drop, drop, DialScript.Connect)
        assertEquals(ConnectResult.Connected(ATT_DEFAULT_MTU), link(dialer).connect(opts))
        assertEquals(4, dialer.ports.size)
        assertEquals(3 * 500L, currentTime)
    }

    @Test
    fun aSilentAttemptEndsAtTheAttemptTimeout() = runTest {
        val dialer = FakeDialer(DialScript.Silent)
        val r = link(dialer).connect(opts.copy(attempts = 2, attemptTimeout = 1.seconds))

        assertIs<ConnectResult.Failed>(r)
        assertEquals(2, r.attempts)
        assertTrue("no connection" in r.detail)
        assertEquals(2_500L, currentTime)
        assertTrue(dialer.ports.all { it.closed && "disconnect" in it.calls })
    }

    @Test
    fun adapterUnavailableAndMissingCharacteristicsAreNotRetried() = runTest {
        val off = FakeDialer(DialScript.Unavailable("Bluetooth is off"))
        assertEquals(ConnectResult.AdapterUnavailable("Bluetooth is off"), link(off).connect(opts))
        assertEquals(1, off.autoConnect.size)

        val noFile = FakeDialer(DialScript.Connect)
        val r = link(noFile).connect(opts.copy(notify = setOf(G2Chars.NOTIFY, G2Chars.FILE_NOTIFY)))
        assertEquals(ConnectResult.MissingCharacteristics(setOf(G2Chars.FILE_NOTIFY)), r)
        assertEquals(1, noFile.ports.size)
        assertTrue(noFile.port.closed)
    }

    @Test
    fun aFailedSubscriptionFailsTheAttempt() = runTest {
        val dialer = FakeDialer(DialScript.Connect)
        dialer.configure = { it.cccdStatus = GattCodes.GATT_INSUFFICIENT_AUTHENTICATION }
        val r = link(dialer).connect(opts.copy(attempts = 1))
        assertIs<ConnectResult.Failed>(r)
        assertEquals(GattCodes.GATT_INSUFFICIENT_AUTHENTICATION, r.code)
    }

    @Test
    fun writeStatusesAreMappedNeverThrown() = runTest {
        val (l, dialer) = connected()
        val port = dialer.port
        val small = ByteArray(10)
        suspend fun write(data: ByteArray = small) = l.write(G2Chars.WRITE, data, WriteMode.WithoutResponse)

        assertEquals(WriteStatus.Ok, write())
        port.writeStatus = GattCodes.GATT_CONNECTION_CONGESTED
        assertEquals(WriteStatus.Failed(GattCodes.GATT_CONNECTION_CONGESTED, "connection congested"), write())
        port.writeStatus = GattCodes.GATT_INVALID_ATTRIBUTE_LENGTH
        assertEquals(WriteStatus.TooLong(10, ATT_DEFAULT_MTU - 3), write())
        port.writeStart = GattCodes.ERROR_GATT_WRITE_REQUEST_BUSY
        assertEquals(WriteStatus.Failed(GattCodes.ERROR_GATT_WRITE_REQUEST_BUSY, "GATT busy"), write())
        port.writeStart = GattCodes.ERROR_DEVICE_NOT_CONNECTED
        assertEquals(WriteStatus.NotConnected, write())

        port.writeStart = GattCodes.STARTED
        port.writeStatus = null
        val timedOut = write()
        assertIs<WriteStatus.Failed>(timedOut)
        assertEquals(null, timedOut.code)

        val before = port.calls.size
        assertEquals(WriteStatus.TooLong(21, 20), write(ByteArray(21)))
        assertEquals(WriteStatus.UnknownCharacteristic(G2Chars.FILE_NOTIFY), l.write(G2Chars.FILE_NOTIFY, small, WriteMode.WithResponse))
        assertEquals(before, port.calls.size, "checked before any ATT write")
    }

    @Test
    fun aFailedWriteDoesNotTouchTheLink() = runTest {
        // g2cc fix 5; v1 G2Session.kt:317 force-dropped here.
        val (l, dialer) = connected()
        val events = record(l)
        dialer.port.writeStatus = GattCodes.GATT_FAILURE
        assertIs<WriteStatus.Failed>(l.write(G2Chars.WRITE, ByteArray(4), WriteMode.WithoutResponse))
        dialer.port.writeStatus = GattCodes.GATT_SUCCESS
        assertEquals(WriteStatus.Ok, l.write(G2Chars.WRITE, ByteArray(4), WriteMode.WithoutResponse))
        runCurrent()
        assertTrue(events.isEmpty())
        assertTrue("disconnect" !in dialer.port.calls && !dialer.port.closed)
    }

    @Test
    fun writesRunOneAtATimeInSubmissionOrder() = runTest {
        val (l, dialer) = connected()
        val port = dialer.port.apply { writeStatus = null }
        val results = (1..3).map { n ->
            async(start = CoroutineStart.UNDISPATCHED) { l.write(G2Chars.WRITE, ByteArray(n), WriteMode.WithoutResponse) }
        }
        runCurrent()
        assertEquals(listOf(1), port.writes.map { it.size }, "the second write waits for the first callback")
        repeat(3) { i ->
            dialer.callbacks.onCharacteristicWrite(G2Chars.WRITE, GattCodes.GATT_SUCCESS)
            runCurrent()
            assertEquals((1..minOf(i + 2, 3)).toList(), port.writes.map { it.size })
        }
        assertEquals(List(3) { WriteStatus.Ok }, results.map { it.await() })
    }

    @Test
    fun mtuComesFromASuccessfulCallbackOnly() = runTest {
        // Fix 1: v1 assumed 247 whenever the MTU looked like 23.
        val (l, dialer) = connected()
        dialer.port.mtuReply = 247 to GattCodes.GATT_FAILURE
        assertEquals(ATT_DEFAULT_MTU, l.requestMtu(247))
        dialer.port.mtuStart = GattCodes.START_REJECTED
        assertEquals(ATT_DEFAULT_MTU, l.requestMtu(247))
        dialer.port.mtuStart = GattCodes.STARTED
        dialer.port.mtuReply = 185 to GattCodes.GATT_SUCCESS
        assertEquals(185, l.requestMtu(247))
        assertEquals(WriteStatus.TooLong(183, 182), l.write(G2Chars.WRITE, ByteArray(183), WriteMode.WithoutResponse))
    }

    @Test
    fun anUnaskedMtuChangeIsAnEvent() = runTest {
        val (l, dialer) = connected()
        val events = record(l)
        dialer.callbacks.onMtuChanged(517, GattCodes.GATT_SUCCESS)
        runCurrent()
        assertEquals(listOf<GattEvent>(GattEvent.MtuChanged(517)), events)
    }

    @Test
    fun tuneAsksBalancedAnd2mAndReportsThePhyInEffect() = runTest {
        // Fixes 2 and 3: the PHY is a hint; what the controller picked comes back as an event.
        val (l, dialer) = connected()
        val events = record(l)
        assertEquals(TuneStatus.Applied, l.tune(ConnPriority.Balanced, PhyPref.Le2M))
        assertTrue("priority Balanced" in dialer.port.calls && "phy Le2M" in dialer.port.calls)
        dialer.callbacks.onPhy(Phy.Le1M, Phy.Le1M, GattCodes.GATT_SUCCESS)
        runCurrent()
        assertEquals(listOf<GattEvent>(GattEvent.PhyChanged(Phy.Le1M, Phy.Le1M)), events)

        dialer.port.priorityAccepted = false
        assertEquals(TuneStatus.Failed, l.tune(ConnPriority.Balanced, PhyPref.Le2M))
        assertEquals(TuneStatus.Failed, link(FakeDialer()).tune(ConnPriority.Balanced, PhyPref.Le2M))
    }

    @Test
    fun aRemoteDropIsReportedOnceAndEndsTheRunningWrite() = runTest {
        val (l, dialer) = connected()
        val events = record(l)
        dialer.port.writeStatus = null
        val pending = async(start = CoroutineStart.UNDISPATCHED) { l.write(G2Chars.WRITE, ByteArray(4), WriteMode.WithoutResponse) }

        dialer.callbacks.onConnectionState(GattCodes.HCI_CONNECTION_TIMEOUT, connected = false)
        dialer.callbacks.onConnectionState(GattCodes.HCI_CONNECTION_TIMEOUT, connected = false)
        runCurrent()

        assertEquals(WriteStatus.NotConnected, pending.await())
        val drop = assertIs<GattEvent.Disconnected>(events.single())
        assertEquals(GattCodes.HCI_CONNECTION_TIMEOUT, drop.reason.code)
        assertEquals(false, drop.reason.byLocal)
        assertTrue(dialer.port.closed, "an open autoConnect client would reconnect by itself")
        assertEquals(WriteStatus.NotConnected, l.write(G2Chars.WRITE, ByteArray(4), WriteMode.WithoutResponse))
    }

    @Test
    fun aLocalDisconnectIsReportedOnceAndLateCallbacksAreIgnored() = runTest {
        val (l, dialer) = connected()
        val events = record(l)
        val old = dialer.callbacks
        l.disconnect()
        old.onConnectionState(GattCodes.HCI_LOCAL_HOST_TERMINATED, connected = false)
        old.onCharacteristicChanged(G2Chars.NOTIFY, byteArrayOf(1))
        runCurrent()

        val drop = assertIs<GattEvent.Disconnected>(events.single())
        assertTrue(drop.reason.byLocal)
        assertTrue("disconnect" in dialer.port.calls && dialer.port.closed)

        // The handle connects again on a fresh client.
        assertEquals(ConnectResult.Connected(ATT_DEFAULT_MTU), l.connect(opts))
        assertEquals(2, dialer.ports.size)
    }

    @Test
    fun onlySubscribedCharacteristicsNotify() = runTest {
        val (l, dialer) = connected()
        val events = record(l)
        dialer.callbacks.onCharacteristicChanged(G2Chars.NOTIFY, byteArrayOf(0xAA.toByte()))
        dialer.callbacks.onCharacteristicChanged(G2Chars.FILE_NOTIFY, byteArrayOf(2))
        runCurrent()
        assertEquals(listOf<GattEvent>(GattEvent.Notify(G2Chars.NOTIFY, byteArrayOf(0xAA.toByte()))), events)
    }

    @Test
    fun theGattSeamCannotBond() {
        // g2cc fix 9: no OS bond. The seam has no such call, and the binding never makes one.
        val seams = listOf(GattPort::class.java, GattDialer::class.java, GattCallbacks::class.java)
        assertTrue(seams.flatMap { it.methods.toList() }.none { m -> listOf("bond", "pair").any { m.name.contains(it, ignoreCase = true) } })
        val sources = java.io.File("src/main/kotlin")
        assertTrue(sources.isDirectory, "run from the module directory (Gradle's default)")
        val offenders = sources.walk().filter { it.extension == "kt" && "createBond" in it.readText() }.toList()
        assertEquals(emptyList(), offenders)
    }
}
