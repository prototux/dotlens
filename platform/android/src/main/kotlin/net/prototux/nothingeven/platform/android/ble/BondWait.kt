package net.prototux.nothingeven.platform.android.ble

import android.bluetooth.BluetoothDevice.BOND_BONDED
import android.bluetooth.BluetoothDevice.BOND_BONDING
import android.bluetooth.BluetoothDevice.BOND_NONE
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.link.BondResult
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The two calls [awaitBond] makes on a device: [AndroidBond] passes a BluetoothDevice, the tests a fake. */
internal interface BondTarget {
    fun bondState(): Int
    fun startBond(): Boolean
}

/** How often [awaitBond] reads the bond state while it waits. Ours. */
internal val BOND_POLL: Duration = 1.seconds

/**
 * D49: asks for a bond unless one is done or under way, then waits for it. The device's bond state is the
 * answer: it is polled every [poll] and read again at the deadline, because the bond-state [broadcasts] may
 * never arrive (AndroidBond). A broadcast BONDED counts only once the state confirms it. NONE is a decline
 * when broadcast, or when polled after BONDING was seen (the OS bond request is asynchronous: the state can still read
 * NONE just after it).
 */
internal suspend fun awaitBond(
    target: BondTarget,
    broadcasts: ReceiveChannel<Int>,
    timeout: Duration,
    poll: Duration = BOND_POLL,
    log: (String) -> Unit,
): BondResult {
    var bonding = when (target.bondState()) {
        BOND_BONDED -> return BondResult.Bonded
        BOND_BONDING -> true.also { log("a pairing is already under way; waiting for it") }
        else -> if (target.startBond()) {
            false
        } else {
            // Android refuses the request while a bond is under way, e.g. one the ring started a moment ago.
            when (target.bondState()) {
                BOND_BONDED -> return BondResult.Bonded
                BOND_BONDING -> true.also { log("a pairing started meanwhile; waiting for it") }
                else -> return BondResult.Failed("Android did not start pairing")
            }
        }
    }
    val result = withTimeoutOrNull(timeout) {
        var outcome: BondResult? = null
        while (outcome == null) {
            val broadcast = withTimeoutOrNull(poll) { broadcasts.receive() }
            val state = target.bondState()
            if (state == BOND_BONDING) bonding = true
            outcome = when {
                state == BOND_BONDED -> BondResult.Bonded
                broadcast == BOND_NONE || (state == BOND_NONE && bonding) -> BondResult.Failed(NOT_PAIRED)
                else -> null
            }
            if (outcome == null && broadcast == BOND_BONDED) log("bond broadcast says bonded, device state $state; waiting")
        }
        outcome
    }
    return result ?: if (target.bondState() == BOND_BONDED) {
        BondResult.Bonded
    } else {
        BondResult.Failed("no answer to the pairing request within $timeout")
    }
}

private const val NOT_PAIRED = "Android did not pair it (the request was declined or timed out, or the ring refused)"
