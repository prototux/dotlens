package net.prototux.nothingeven.platform.desktop.ble

import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus

/** ATT default MTU before any exchange (Core spec Vol 3 Part F §3.2.8). */
internal const val ATT_DEFAULT_MTU = 23

/** Opcode + handle bytes in an ATT write PDU. */
internal const val ATT_WRITE_OVERHEAD = 3

/** Longest attribute value (Core spec Vol 3 Part F §3.2.9). BlueZ turns a longer acknowledged write into a long write. */
internal const val ATT_MAX_VALUE = 512

/**
 * Largest payload one write may carry. Without response it must fit one PDU; with response BlueZ can
 * split it into prepare/execute writes (unverified on hardware whether the G2 accepts those).
 */
internal fun maxWriteLength(mtu: Int, mode: WriteMode): Int = when (mode) {
    WriteMode.WithoutResponse -> mtu - ATT_WRITE_OVERHEAD
    WriteMode.WithResponse -> ATT_MAX_VALUE
}

/**
 * Maps a failed `WriteValue` to a [WriteStatus]. A failed write never ends the link: only the device's
 * `Connected` property going false does (g2cc fix 5).
 */
internal fun writeStatusOf(error: BluezError, size: Int, max: Int): WriteStatus = when {
    error.name == Bluez.ERR_INVALID_LENGTH -> WriteStatus.TooLong(size, max)
    error.name == Bluez.ERR_NOT_CONNECTED || error.name == Bluez.ERR_UNKNOWN_OBJECT -> WriteStatus.NotConnected
    // bluez gatt-client.c answers a write on a dropped link with Failed("Not connected"); unverified on hardware.
    error.name == Bluez.ERR_FAILED && error.detail.contains("not connected", ignoreCase = true) -> WriteStatus.NotConnected
    else -> WriteStatus.Failed(code = null, detail = "${error.name}: ${error.detail}")
}

/** Maps a failed `ReadValue`; reads share the write statuses (`ReadResult.Failed`). */
internal fun readStatusOf(error: BluezError): WriteStatus = when {
    error.name == Bluez.ERR_NOT_CONNECTED || error.name == Bluez.ERR_UNKNOWN_OBJECT -> WriteStatus.NotConnected
    error.name == Bluez.ERR_FAILED && error.detail.contains("not connected", ignoreCase = true) -> WriteStatus.NotConnected
    else -> WriteStatus.Failed(code = null, detail = "${error.name}: ${error.detail}")
}
