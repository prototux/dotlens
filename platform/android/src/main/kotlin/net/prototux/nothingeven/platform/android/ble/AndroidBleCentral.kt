package net.prototux.nothingeven.platform.android.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.BondResult
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.ScanFilter
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import android.bluetooth.le.ScanFilter as RadioScanFilter

/** Bluetooth is off, absent, or BLUETOOTH_SCAN/CONNECT is not granted. */
class BluetoothUnavailableException(val detail: String, cause: Throwable? = null) : Exception(detail, cause)

/** `ScanCallback.onScanFailed`; [code] is one of `ScanCallback.SCAN_FAILED_*`. */
class ScanFailedException(val code: Int) : Exception("BLE scan failed (code $code)")

/**
 * [BleCentral] over `android.bluetooth`. Never bonds the glasses (g2cc fix 9): the G2 authenticates at the
 * application level and the PairingStore remembers its addresses, so [link] reconnects without a scan (fix 14).
 * [bond] is only for the R1 (D49, [AndroidBond]). A link dials the handle a scan of this process saw when there
 * is one ([ScannedDevices]: it keeps the address type).
 *
 * [scan] fails with [BluetoothUnavailableException] or [ScanFailedException].
 */
class AndroidBleCentral(
    context: Context,
    private val log: (String) -> Unit = { Log.i(TAG, it) },
) : BleCentral {
    private val app = context.applicationContext
    private val manager: BluetoothManager? = app.getSystemService(BluetoothManager::class.java)
    private val links = ConcurrentHashMap<BdAddr, GattLink>()
    private val scanned = ScannedDevices<BluetoothDevice>()

    @SuppressLint("MissingPermission")
    override fun scan(filter: ScanFilter): Flow<Advert> = callbackFlow {
        val adapter = manager?.adapter
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
            ?: throw BluetoothUnavailableException(if (adapter == null) "no Bluetooth adapter" else "Bluetooth is off")
        val gate = AdvertGate(filter)
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = offer(result)

            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::offer)

            override fun onScanFailed(errorCode: Int) {
                close(ScanFailedException(errorCode))
            }

            private fun offer(result: ScanResult) {
                val advert = advertOf(result) ?: return
                if (!gate.admit(advert)) return
                scanned.saw(advert.addr, result.device)
                trySend(advert)
            }
        }
        try {
            scanner.startScan(radioFilters(filter), SETTINGS, callback)
        } catch (e: SecurityException) {
            throw BluetoothUnavailableException("BLUETOOTH_SCAN not granted", e)
        }
        awaitClose {
            try {
                scanner.stopScan(callback)
            } catch (e: RuntimeException) {
                // SecurityException after a revoked grant, IllegalStateException when Bluetooth went off meanwhile.
                log("stopScan: ${e.message}")
            }
        }
    }.buffer(Channel.UNLIMITED) // An admitted advert is never offered again, so none may be dropped.

    /**
     * The same handle for the same address, so its event flow stays continuous across reconnects. Each link
     * has its own short wake lock for connects the stack completes while the phone sleeps (D26); the tag
     * carries no address, since wake-lock tags show up in the system's battery statistics.
     */
    private val bonds = AndroidBond(app, log)

    @SuppressLint("MissingPermission")
    override suspend fun bond(addr: BdAddr, timeout: Duration): BondResult {
        val adapter = manager?.adapter ?: return BondResult.Failed("no Bluetooth adapter")
        return try {
            val random = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && AddressTypes.looksRandomStatic(addr)
            val device = scanned[addr] ?: if (random) {
                adapter.getRemoteLeDevice(addr.value, BluetoothDevice.ADDRESS_TYPE_RANDOM)
            } else {
                adapter.getRemoteDevice(addr.value)
            }
            bonds.bond(adapter, device, addr, timeout)
        } catch (e: SecurityException) {
            BondResult.Failed("BLUETOOTH_CONNECT not granted: ${e.message}")
        } catch (e: IllegalArgumentException) {
            BondResult.Failed("invalid address $addr: ${e.message}")
        }
    }

    override fun link(addr: BdAddr): GattLink = links.computeIfAbsent(addr) { a ->
        AndroidGattLink(a, BluetoothGattDialer(app, manager, a, log) { scanned[a] }, stackWake = PartialStackWake(app, STACK_WAKE_TAG), log = log)
    }

    @SuppressLint("MissingPermission")
    private fun advertOf(result: ScanResult): Advert? {
        val addr = BdAddr.parse(result.device.address) ?: return null
        val name = result.scanRecord?.deviceName ?: try {
            result.device.name
        } catch (_: SecurityException) {
            null
        }
        val services = result.scanRecord?.serviceUuids.orEmpty().map { it.uuid.toKotlin() }.toSet()
        return Advert(addr, name, result.rssi, services)
    }

    private fun radioFilters(filter: ScanFilter): List<RadioScanFilter>? = when (val r = radioFilterOf(filter)) {
        is RadioFilter.Addresses -> r.addresses.map { RadioScanFilter.Builder().setDeviceAddress(it.value).build() }
        is RadioFilter.Services -> r.services.map { RadioScanFilter.Builder().setServiceUuid(ParcelUuid(it.toJava())).build() }
        RadioFilter.None -> null
    }

    private companion object {
        const val TAG = "NothingEven.ble"
        const val STACK_WAKE_TAG = "NothingEven:reconnect"
        val SETTINGS: ScanSettings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
    }
}
