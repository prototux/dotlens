package net.prototux.dotlens.platform.android.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.CharId
import net.prototux.dotlens.core.link.ConnPriority
import net.prototux.dotlens.core.link.PhyPref
import net.prototux.dotlens.core.link.WriteMode
import java.util.UUID
import kotlin.uuid.Uuid

private const val NO_ADAPTER = "no Bluetooth adapter"

/**
 * [GattDialer] over `BluetoothDevice.connectGatt` (LE transport). A missing BLUETOOTH_CONNECT grant
 * surfaces as a SecurityException on every call; it is caught here and mapped to a status. The handle comes,
 * in order, from a scan of this process ([scanned], it carries the address type), the bonded devices (the ring
 * after D49, the stack keeps its type), else the address: as random on Android 13+ for a device that may use a
 * random static address ([AddressTypes]), otherwise as public.
 */
@SuppressLint("MissingPermission")
internal class BluetoothGattDialer(
    private val context: Context,
    private val manager: BluetoothManager?,
    private val addr: BdAddr,
    private val log: (String) -> Unit,
    private val scanned: () -> BluetoothDevice? = { null },
) : GattDialer {
    @Volatile
    private var toldAddressOnly = false

    override fun unavailable(): String? {
        val adapter = manager?.adapter ?: return NO_ADAPTER
        return if (adapter.isEnabled) null else "Bluetooth is off"
    }

    override fun dial(autoConnect: Boolean, callbacks: GattCallbacks, mayBeRandomStatic: Boolean): Dial {
        unavailable()?.let { return Dial.Unavailable(it) }
        val adapter = manager?.adapter ?: return Dial.Unavailable(NO_ADAPTER)
        return try {
            val device = scanned() ?: bonded(adapter) ?: byAddress(adapter, mayBeRandomStatic)
            device.connectGatt(context, autoConnect, CallbackBridge(callbacks), BluetoothDevice.TRANSPORT_LE)
                ?.let { Dial.Started(BluetoothGattPort(it, log)) }
                ?: Dial.Failed("connectGatt returned null")
        } catch (e: SecurityException) {
            Dial.Unavailable("BLUETOOTH_CONNECT not granted: ${e.message}")
        } catch (e: IllegalArgumentException) {
            Dial.Failed("invalid address $addr: ${e.message}")
        }
    }

    private fun bonded(adapter: BluetoothAdapter): BluetoothDevice? =
        adapter.bondedDevices.orEmpty().firstOrNull { it.address.equals(addr.value, ignoreCase = true) }

    private fun byAddress(adapter: BluetoothAdapter, mayBeRandomStatic: Boolean): BluetoothDevice {
        val random = AddressTypes.dialAsRandom(addr, mayBeRandomStatic, Build.VERSION.SDK_INT)
        if (!toldAddressOnly) {
            log("$addr: dialling by address as ${if (random) "random static" else "public"} (no scan or bond knows it)")
            toldAddressOnly = true
        }
        return if (random && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            adapter.getRemoteLeDevice(addr.value, BluetoothDevice.ADDRESS_TYPE_RANDOM)
        } else {
            adapter.getRemoteDevice(addr.value)
        }
    }
}

@SuppressLint("MissingPermission")
private class BluetoothGattPort(private val gatt: BluetoothGatt, private val log: (String) -> Unit) : GattPort {

    private fun characteristic(ch: CharId): BluetoothGattCharacteristic? =
        gatt.getService(ch.service.toJava())?.getCharacteristic(ch.characteristic.toJava())

    override fun discoverServices(): Int = guarded { gatt.discoverServices().toStart() }

    override fun has(ch: CharId): Boolean = characteristic(ch) != null

    // Ported from evenapp v1 ble/GattDevice.kt enableNotify: indicate only when the characteristic cannot notify.
    override fun enableNotify(ch: CharId): Int = guarded {
        val c = characteristic(ch) ?: return@guarded GattCodes.START_REJECTED
        if (!gatt.setCharacteristicNotification(c, true)) return@guarded GattCodes.START_REJECTED
        val cccd = c.getDescriptor(CCCD) ?: return@guarded GattCodes.START_REJECTED
        val indicateOnly = c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 &&
            c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0
        val value = if (indicateOnly) {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) gatt.writeDescriptor(cccd, value) else legacyWrite(cccd, value)
    }

    override fun write(ch: CharId, data: ByteArray, mode: WriteMode): Int = guarded {
        val c = characteristic(ch) ?: return@guarded GattCodes.START_REJECTED
        val type = when (mode) {
            WriteMode.WithResponse -> BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            WriteMode.WithoutResponse -> BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) gatt.writeCharacteristic(c, data, type) else legacyWrite(c, data, type)
    }

    override fun read(ch: CharId): Int = guarded {
        val c = characteristic(ch) ?: return@guarded GattCodes.START_REJECTED
        gatt.readCharacteristic(c).toStart()
    }

    /** API 31-32: the value travels in the shared attribute object; only a boolean comes back. */
    @Suppress("DEPRECATION")
    private fun legacyWrite(d: BluetoothGattDescriptor, value: ByteArray): Int {
        d.value = value
        return gatt.writeDescriptor(d).toStart()
    }

    @Suppress("DEPRECATION")
    private fun legacyWrite(c: BluetoothGattCharacteristic, data: ByteArray, type: Int): Int {
        c.writeType = type
        c.value = data
        return gatt.writeCharacteristic(c).toStart()
    }

    override fun requestMtu(mtu: Int): Int = guarded { gatt.requestMtu(mtu).toStart() }

    override fun requestPriority(priority: ConnPriority): Boolean = guarded {
        gatt.requestConnectionPriority(
            when (priority) {
                ConnPriority.Balanced -> BluetoothGatt.CONNECTION_PRIORITY_BALANCED
                ConnPriority.High -> BluetoothGatt.CONNECTION_PRIORITY_HIGH
                ConnPriority.LowPower -> BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER
            },
        ).toStart()
    } == GattCodes.STARTED

    override fun preferPhy(phy: PhyPref): Boolean = guarded {
        val mask = when (phy) {
            PhyPref.Le1M -> BluetoothDevice.PHY_LE_1M_MASK
            PhyPref.Le2M -> BluetoothDevice.PHY_LE_2M_MASK
        }
        // A hint: the controller stays on 1M if the G2 declines (the stock capture shows 1M only).
        gatt.setPreferredPhy(mask, mask, BluetoothDevice.PHY_OPTION_NO_PREFERRED)
        gatt.readPhy()
        GattCodes.STARTED
    } == GattCodes.STARTED

    override fun disconnect() {
        guarded { gatt.disconnect(); GattCodes.STARTED }
    }

    override fun close() {
        guarded { gatt.close(); GattCodes.STARTED }
    }

    private inline fun guarded(block: () -> Int): Int = try {
        block()
    } catch (e: SecurityException) {
        log("GATT call refused: ${e.message}")
        GattCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION
    }

    private fun Boolean.toStart(): Int = if (this) GattCodes.STARTED else GattCodes.START_REJECTED

    private companion object {
        /** Client Characteristic Configuration Descriptor (Bluetooth assigned number 0x2902). */
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

/** Translates `BluetoothGattCallback` (Binder threads) to [GattCallbacks]. */
private class CallbackBridge(private val to: GattCallbacks) : BluetoothGattCallback() {
    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
        when (newState) {
            BluetoothProfile.STATE_CONNECTED -> to.onConnectionState(status, connected = true)
            BluetoothProfile.STATE_DISCONNECTED -> to.onConnectionState(status, connected = false)
        }
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = to.onServicesDiscovered(status)

    override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) = to.onMtuChanged(mtu, status)

    override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
        descriptor.characteristic?.charId()?.let { to.onDescriptorWrite(it, status) }
    }

    override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
        characteristic.charId()?.let { to.onCharacteristicWrite(it, status) }
    }

    override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
        characteristic.charId()?.let { to.onCharacteristicRead(it, value, status) }
    }

    /** API 31-32 only, like the legacy [onCharacteristicChanged] below. */
    @Deprecated("Deprecated in API 33")
    override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        @Suppress("DEPRECATION")
        val value = characteristic.value?.copyOf() ?: ByteArray(0)
        characteristic.charId()?.let { to.onCharacteristicRead(it, value, status) }
    }

    override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        characteristic.charId()?.let { to.onCharacteristicChanged(it, value) }
    }

    /** API 31-32 only; from API 33 the framework calls the overload above instead. */
    @Deprecated("Deprecated in API 33")
    override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        // Copied: before API 33 the characteristic's value array is reused by the next notification.
        @Suppress("DEPRECATION")
        val value = characteristic.value?.copyOf() ?: ByteArray(0)
        characteristic.charId()?.let { to.onCharacteristicChanged(it, value) }
    }

    override fun onPhyUpdate(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) =
        to.onPhy(phyOf(txPhy), phyOf(rxPhy), status)

    override fun onPhyRead(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) =
        to.onPhy(phyOf(txPhy), phyOf(rxPhy), status)
}

private fun BluetoothGattCharacteristic.charId(): CharId? = service?.let { CharId(it.uuid.toKotlin(), uuid.toKotlin()) }

internal fun Uuid.toJava(): UUID = toLongs { msb, lsb -> UUID(msb, lsb) }

internal fun UUID.toKotlin(): Uuid = Uuid.fromLongs(mostSignificantBits, leastSignificantBits)
