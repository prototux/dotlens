package net.prototux.dotlens.platform.android.ble

import net.prototux.dotlens.core.link.CharId
import net.prototux.dotlens.core.link.ConnPriority
import net.prototux.dotlens.core.link.Phy
import net.prototux.dotlens.core.link.PhyPref
import net.prototux.dotlens.core.link.WriteMode

/**
 * The slice of `android.bluetooth.BluetoothGatt` the link uses, in plain Kotlin types, so [AndroidGattLink]
 * runs on the JVM against a fake. Each start call returns at once with a start code ([GattCodes.STARTED] or
 * why it was refused); the result arrives later on [GattCallbacks].
 *
 * There is deliberately no bonding call: the G2 authenticates at the application level (g2cc fix 9).
 */
internal interface GattPort {
    fun discoverServices(): Int

    /** True once services are discovered and [ch] is among them. */
    fun has(ch: CharId): Boolean

    /** Routes [ch] locally and writes its CCCD (notify, or indicate when the characteristic only indicates). */
    fun enableNotify(ch: CharId): Int

    fun write(ch: CharId, data: ByteArray, mode: WriteMode): Int

    fun read(ch: CharId): Int

    fun requestMtu(mtu: Int): Int

    fun requestPriority(priority: ConnPriority): Boolean

    /** Submits the PHY preference and asks for the PHY in effect; both answer on [GattCallbacks.onPhy]. */
    fun preferPhy(phy: PhyPref): Boolean

    fun disconnect()

    /** Releases the Android GATT client; no callback arrives afterwards. */
    fun close()
}

/** `BluetoothGattCallback`, translated. Called on Binder threads. */
internal interface GattCallbacks {
    fun onConnectionState(status: Int, connected: Boolean)
    fun onServicesDiscovered(status: Int)
    fun onMtuChanged(mtu: Int, status: Int)
    fun onDescriptorWrite(ch: CharId, status: Int)
    fun onCharacteristicWrite(ch: CharId, status: Int)

    /** [value] is empty when the read failed. */
    fun onCharacteristicRead(ch: CharId, value: ByteArray, status: Int)
    fun onCharacteristicChanged(ch: CharId, value: ByteArray)

    /** [tx]/[rx] are null for a PHY this code does not know. */
    fun onPhy(tx: Phy?, rx: Phy?, status: Int)
}

internal sealed interface Dial {
    class Started(val port: GattPort) : Dial

    /** Bluetooth off, no adapter, or BLUETOOTH_CONNECT not granted. */
    data class Unavailable(val detail: String) : Dial

    data class Failed(val detail: String) : Dial
}

/** Opens a GATT client to one address (`BluetoothDevice.connectGatt`). */
internal interface GattDialer {
    /** Why nothing can connect now (Bluetooth off, no adapter), or null. */
    fun unavailable(): String?

    /** [mayBeRandomStatic]: see [net.prototux.dotlens.core.link.ConnectOpts.mayBeRandomStatic]. */
    fun dial(autoConnect: Boolean, callbacks: GattCallbacks, mayBeRandomStatic: Boolean): Dial
}
