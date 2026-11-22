package net.prototux.nothingeven.platform.android.ble

import net.prototux.nothingeven.core.link.Phy
import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus

/**
 * Android Bluetooth status values as plain ints, so the mapping below is testable on the JVM. Public values
 * were checked with `javap -constants` against the android-37 `android.jar`.
 */
internal object GattCodes {
    /** Our start code for an accepted call (`BluetoothStatusCodes.SUCCESS` or a `true` return). */
    const val STARTED = 0

    /** Our start code for a `false` return: Android gives no reason (usually busy or not connected). */
    const val START_REJECTED = -1

    // BluetoothGatt.GATT_*: callback status.
    const val GATT_SUCCESS = 0
    const val GATT_READ_NOT_PERMITTED = 2
    const val GATT_WRITE_NOT_PERMITTED = 3
    const val GATT_INSUFFICIENT_AUTHENTICATION = 5
    const val GATT_REQUEST_NOT_SUPPORTED = 6
    const val GATT_INSUFFICIENT_AUTHORIZATION = 8
    const val GATT_INVALID_ATTRIBUTE_LENGTH = 13
    const val GATT_INSUFFICIENT_ENCRYPTION = 15

    /** Not public: the stack's generic GATT_ERROR (AOSP `gatt_api.h`), the usual status of a failed connect. */
    const val GATT_ERROR = 0x85
    const val GATT_CONNECTION_CONGESTED = 0x8F
    const val GATT_FAILURE = 0x101

    // BluetoothStatusCodes: start codes of the API 33 write calls.
    const val ERROR_BLUETOOTH_NOT_ENABLED = 1
    /** Hidden in the SDK; AOSP `BluetoothStatusCodes.ERROR_DEVICE_NOT_CONNECTED`. Unverified on hardware. */
    const val ERROR_DEVICE_NOT_CONNECTED = 4
    const val ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION = 6
    const val ERROR_PROFILE_SERVICE_NOT_BOUND = 9
    const val ERROR_GATT_WRITE_NOT_ALLOWED = 200
    const val ERROR_GATT_WRITE_REQUEST_BUSY = 201

    // HCI reasons reported as the status of a disconnect (Core spec Vol 1 Part F §1.3).
    const val HCI_CONNECTION_TIMEOUT = 0x08
    const val HCI_REMOTE_USER_TERMINATED = 0x13
    const val HCI_LOCAL_HOST_TERMINATED = 0x16
    const val HCI_LMP_RESPONSE_TIMEOUT = 0x22
    const val HCI_FAILED_TO_ESTABLISH = 0x3E

    // BluetoothDevice.PHY_LE_*.
    const val PHY_LE_1M = 1
    const val PHY_LE_2M = 2
    const val PHY_LE_CODED = 3
}

/** ATT default MTU before any exchange (Core spec Vol 3 Part F §3.2.8). */
internal const val ATT_DEFAULT_MTU = 23

/** Opcode + handle bytes in an ATT write PDU. */
internal const val ATT_WRITE_OVERHEAD = 3

/** Longest attribute value (Core spec Vol 3 Part F §3.2.9); Android turns a longer acknowledged write into a long write. */
internal const val ATT_MAX_VALUE = 512

/** Largest payload one write may carry: one PDU without response, a long write with response. */
internal fun maxWriteLength(mtu: Int, mode: WriteMode): Int = when (mode) {
    WriteMode.WithoutResponse -> mtu - ATT_WRITE_OVERHEAD
    WriteMode.WithResponse -> ATT_MAX_VALUE
}

/** Maps a refused start of a write (fix 10: the status is checked, never assumed). */
internal fun startStatusOf(code: Int): WriteStatus = when (code) {
    GattCodes.ERROR_DEVICE_NOT_CONNECTED,
    GattCodes.ERROR_PROFILE_SERVICE_NOT_BOUND,
    GattCodes.ERROR_BLUETOOTH_NOT_ENABLED -> WriteStatus.NotConnected
    else -> WriteStatus.Failed(code, startCodeName(code))
}

/** Maps the status of `onCharacteristicWrite`. A failed write never ends the link (g2cc fix 5). */
internal fun writeStatusOf(status: Int, size: Int, max: Int): WriteStatus = when (status) {
    GattCodes.GATT_SUCCESS -> WriteStatus.Ok
    GattCodes.GATT_INVALID_ATTRIBUTE_LENGTH -> WriteStatus.TooLong(size, max)
    else -> WriteStatus.Failed(status, gattStatusName(status))
}

/** Maps the status of a failed `onCharacteristicRead`; reads share the write statuses (`ReadResult.Failed`). */
internal fun readStatusOf(status: Int): WriteStatus = WriteStatus.Failed(status, gattStatusName(status))

internal fun startCodeName(code: Int): String = when (code) {
    GattCodes.START_REJECTED -> "rejected by the Android stack (busy or not connected)"
    GattCodes.ERROR_BLUETOOTH_NOT_ENABLED -> "Bluetooth not enabled"
    GattCodes.ERROR_DEVICE_NOT_CONNECTED -> "device not connected"
    GattCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION -> "BLUETOOTH_CONNECT not granted"
    GattCodes.ERROR_PROFILE_SERVICE_NOT_BOUND -> "Bluetooth service not bound"
    GattCodes.ERROR_GATT_WRITE_NOT_ALLOWED -> "write not allowed"
    GattCodes.ERROR_GATT_WRITE_REQUEST_BUSY -> "GATT busy"
    else -> "start code $code"
}

internal fun gattStatusName(status: Int): String = when (status) {
    GattCodes.GATT_SUCCESS -> "success"
    GattCodes.GATT_READ_NOT_PERMITTED -> "read not permitted"
    GattCodes.GATT_WRITE_NOT_PERMITTED -> "write not permitted"
    GattCodes.GATT_INSUFFICIENT_AUTHENTICATION -> "insufficient authentication"
    GattCodes.GATT_REQUEST_NOT_SUPPORTED -> "request not supported"
    GattCodes.GATT_INSUFFICIENT_AUTHORIZATION -> "insufficient authorization"
    GattCodes.GATT_INVALID_ATTRIBUTE_LENGTH -> "invalid attribute length"
    GattCodes.GATT_INSUFFICIENT_ENCRYPTION -> "insufficient encryption"
    GattCodes.GATT_ERROR -> "GATT_ERROR (133)"
    GattCodes.GATT_CONNECTION_CONGESTED -> "connection congested"
    GattCodes.GATT_FAILURE -> "GATT failure"
    else -> "GATT status $status"
}

/** For [net.prototux.nothingeven.core.link.DisconnectReason.detail] and logs. */
internal fun disconnectName(status: Int): String = when (status) {
    GattCodes.GATT_SUCCESS -> "normal"
    GattCodes.HCI_CONNECTION_TIMEOUT -> "supervision timeout"
    GattCodes.HCI_REMOTE_USER_TERMINATED -> "terminated by the peer"
    GattCodes.HCI_LOCAL_HOST_TERMINATED -> "terminated by the phone"
    GattCodes.HCI_LMP_RESPONSE_TIMEOUT -> "LL response timeout"
    GattCodes.HCI_FAILED_TO_ESTABLISH -> "failed to establish"
    else -> gattStatusName(status)
}

internal fun phyOf(code: Int): Phy? = when (code) {
    GattCodes.PHY_LE_1M -> Phy.Le1M
    GattCodes.PHY_LE_2M -> Phy.Le2M
    GattCodes.PHY_LE_CODED -> Phy.LeCoded
    else -> null
}
