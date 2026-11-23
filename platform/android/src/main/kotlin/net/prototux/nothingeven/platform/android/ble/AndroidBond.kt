package net.prototux.nothingeven.platform.android.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BondResult
import kotlin.time.Duration

/**
 * D49: an OS bond for the R1 ring only, asked from the Devices screen while the app is in the foreground, so
 * Android shows its pairing prompt (Just Works: the user taps Pair, no code). Waits for BOND_BONDED or for the
 * bond to fall back to BOND_NONE (declined, timed out, refused by the ring). The glasses are never bonded
 * (g2cc fix 9). Unverified on hardware.
 */
@SuppressLint("MissingPermission")
internal class AndroidBond(private val context: Context, private val log: (String) -> Unit) {
    suspend fun bond(adapter: BluetoothAdapter, device: BluetoothDevice, addr: BdAddr, timeout: Duration): BondResult {
        if (device.bondState == BluetoothDevice.BOND_BONDED) return BondResult.Bonded
        val result = CompletableDeferred<BondResult>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val d = intent.device() ?: return
                if (!d.address.equals(addr.value, ignoreCase = true)) return
                when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)) {
                    BluetoothDevice.BOND_BONDED -> result.complete(BondResult.Bonded)
                    BluetoothDevice.BOND_NONE -> result.complete(BondResult.Failed(NOT_PAIRED))
                }
            }
        }
        // Registered before createBond, so a bond that completes at once is not missed.
        val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        return try {
            if (!adapter.isEnabled) return BondResult.Failed("Bluetooth is off")
            log("$addr: asking Android to pair the ring (D49)")
            if (!device.createBond()) return BondResult.Failed("Android did not start pairing")
            withTimeoutOrNull(timeout) { result.await() } ?: BondResult.Failed("no answer to the pairing request within $timeout")
        } finally {
            context.unregisterReceiver(receiver)
        }
    }

    private fun Intent.device(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    private companion object {
        const val NOT_PAIRED = "Android did not pair it (the request was declined or timed out, or the ring refused)"
    }
}
