package net.prototux.nothingeven.platform.android.ble

import android.bluetooth.BluetoothDevice.BOND_BONDED
import android.bluetooth.BluetoothDevice.BOND_BONDING
import android.bluetooth.BluetoothDevice.BOND_NONE
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.link.BondResult
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * D49 bond wait. The bond-state broadcast is a hint (it may not reach this receiver, see [AndroidBond]); the
 * device's bond state, polled and re-read at the deadline, is the answer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BondWaitTest {
    private val timeout = 60.seconds
    private val poll = 1.seconds

    /** Bond state as a function of virtual time (ms); [startsBond] is what startBond answers. */
    private class FakeTarget(private val scope: TestScope, private val startsBond: Boolean = true, private val stateAt: (Long) -> Int) : BondTarget {
        var creates = 0
        override fun bondState(): Int = stateAt(scope.currentTime)
        override fun startBond(): Boolean { creates++; return startsBond }
    }

    @Test
    fun aBondSeenOnlyInTheDeviceStateIsBonded() = runTest {
        // No broadcast ever arrives (the receiver missed it); Android bonds the ring 5 s in.
        val target = FakeTarget(this) { t -> if (t < 5_000) BOND_BONDING else BOND_BONDED }
        assertEquals(BondResult.Bonded, awaitBond(target, Channel(Channel.UNLIMITED), timeout, poll) {})
        assertTrue(currentTime < timeout.inWholeMilliseconds, "noticed by polling, not at the deadline")
    }

    @Test
    fun theStateIsReadAgainAtTheDeadline() = runTest {
        // Polling slower than the timeout: only the final re-read sees the bond.
        val target = FakeTarget(this) { t -> if (t < 30_000) BOND_BONDING else BOND_BONDED }
        assertEquals(BondResult.Bonded, awaitBond(target, Channel(Channel.UNLIMITED), timeout, timeout * 2) {})
    }

    @Test
    fun aBondTheRingAlreadyStartedIsWaitedForWithoutAskingAgain() = runTest {
        val broadcasts = Channel<Int>(Channel.UNLIMITED)
        var bonded = false
        val target = FakeTarget(this, startsBond = false) { if (bonded) BOND_BONDED else BOND_BONDING }
        launch { delay(3_000); bonded = true; broadcasts.send(BOND_BONDED) }
        assertEquals(BondResult.Bonded, awaitBond(target, broadcasts, timeout, poll) {})
        assertEquals(0, target.creates, "no bond is requested while a bond is in progress")
    }

    @Test
    fun aRefusedBondRequestWhileBondingJustStartedIsWaitedFor() = runTest {
        // The bond request loses a race with a bond the ring started: false, but the device is now bonding.
        var calls = 0
        val target = object : BondTarget {
            override fun bondState(): Int = when {
                calls++ == 0 -> BOND_NONE
                currentTime < 4_000 -> BOND_BONDING
                else -> BOND_BONDED
            }
            override fun startBond() = false
        }
        assertEquals(BondResult.Bonded, awaitBond(target, Channel(Channel.UNLIMITED), timeout, poll) {})
    }

    @Test
    fun aRefusedBondRequestWithNoBondUnderWayFails() = runTest {
        val target = FakeTarget(this, startsBond = false) { BOND_NONE }
        val result = awaitBond(target, Channel(Channel.UNLIMITED), timeout, poll) {}
        assertEquals(BondResult.Failed("Android did not start pairing"), result)
    }

    @Test
    fun aPolledNoneBeforeBondingStartsIsNotADecline() = runTest {
        // the bond request is asynchronous: the state can read NONE for a moment before BONDING.
        val target = FakeTarget(this) { t -> when { t < 2_500 -> BOND_NONE; t < 6_000 -> BOND_BONDING; else -> BOND_BONDED } }
        assertEquals(BondResult.Bonded, awaitBond(target, Channel(Channel.UNLIMITED), timeout, poll) {})
    }

    @Test
    fun aDeclineSeenOnlyInTheDeviceStateFailsAtOnce() = runTest {
        val target = FakeTarget(this) { t -> if (t < 4_000) BOND_BONDING else BOND_NONE }
        assertIs<BondResult.Failed>(awaitBond(target, Channel(Channel.UNLIMITED), timeout, poll) {})
        assertTrue(currentTime < 10_000, "a decline is not left to the 60 s timeout (took $currentTime ms)")
    }

    @Test
    fun aNoneBroadcastIsADecline() = runTest {
        val broadcasts = Channel<Int>(Channel.UNLIMITED)
        val target = FakeTarget(this) { BOND_BONDING }
        launch { delay(2_000); broadcasts.send(BOND_NONE) }
        assertIs<BondResult.Failed>(awaitBond(target, broadcasts, timeout, poll) {})
    }

    @Test
    fun aBondedBroadcastTheDeviceStateDoesNotConfirmIsIgnored() = runTest {
        // The receiver is exported; the broadcast is protected, but the device state stays the authority.
        val broadcasts = Channel<Int>(Channel.UNLIMITED)
        val target = FakeTarget(this) { BOND_BONDING }
        broadcasts.send(BOND_BONDED)
        assertIs<BondResult.Failed>(awaitBond(target, broadcasts, timeout, poll) {})
        assertEquals(timeout.inWholeMilliseconds, currentTime)
    }

    @Test
    fun theBondReceiverIsExportedSoTheBluetoothProcessCanReachIt() {
        // ACTION_BOND_STATE_CHANGED comes from the Bluetooth module (uid 1002), which a not-exported receiver
        // does not accept (only root and system uids pass). It is a protected broadcast, so apps cannot fake it.
        val src = File("src/main/kotlin/net/prototux/nothingeven/platform/android/ble/AndroidBond.kt").readText()
        assertTrue("Context.RECEIVER_EXPORTED" in src)
        assertFalse("RECEIVER_NOT_EXPORTED" in src)
    }
}
