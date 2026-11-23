package net.prototux.nothingeven.platform.android.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import kotlinx.coroutines.channels.Channel
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BondResult
import kotlin.time.Duration

/**
 * D49: an OS bond for the R1 ring only, asked from the Devices screen while the app is in the foreground, so
 * Android shows its pairing prompt (Just Works: the user taps Pair, no code). [awaitBond] waits for BOND_BONDED
 * or for the bond to fall back to BOND_NONE (declined, timed out, refused by the ring), reading the device's
 * bond state as well as the broadcast. The glasses are never bonded (g2cc fix 9). Unverified on hardware.
 *
 * The receiver is exported: ACTION_BOND_STATE_CHANGED is sent by the Bluetooth module (its own uid since
 * Android 13), and a not-exported receiver only takes broadcasts from root, system and this app (AOSP's
 * checkComponentPermission; read from the source, not seen on a device). The action is a protected broadcast,
 * so no app can send it, and [awaitBond] trusts a BONDED only once the device state says so.
 */
@SuppressLint("MissingPermission")
internal class AndroidBond(private val context: Context, private val log: (String) -> Unit) {
    suspend fun bond(adapter: BluetoothAdapter, device: BluetoothDevice, addr: BdAddr, timeout: Duration): BondResult {
        if (device.bondState == BluetoothDevice.BOND_BONDED) return BondResult.Bonded
        if (!adapter.isEnabled) return BondResult.Failed("Bluetooth is off")
        val states = Channel<Int>(Channel.UNLIMITED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val d = intent.device() ?: return
                if (!d.address.equals(addr.value, ignoreCase = true)) return
                states.trySend(intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR))
            }
        }
        // Registered before createBond, so a bond that completes at once is not missed.
        val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        return try {
            log("$addr: asking Android to pair the ring (D49)")
            val target = object : BondTarget {
                override fun bondState() = device.bondState
                override fun startBond() = device.createBond()
            }
            awaitBond(target, states, timeout) { log("$addr: $it") }
        } finally {
            context.unregisterReceiver(receiver)
            states.close()
        }
    }

    private fun Intent.device(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
}
