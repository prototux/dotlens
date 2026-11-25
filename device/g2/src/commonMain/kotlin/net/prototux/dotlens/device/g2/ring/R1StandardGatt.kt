package net.prototux.nothingeven.device.g2.ring

import kotlin.uuid.Uuid
import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.readOrNull

/**
 * The R1's standard GATT services (`RING.md` "Phone ↔ ring link"): Battery `2a19` and Device Information
 * `2a24`-`2a28`. They need no command session, so they answer even while another app holds the ring's.
 * The vendor command channel is [net.prototux.nothingeven.device.g2.protocol.R1Gatt].
 */
object R1StandardGatt {
    private fun sig(short: String) = Uuid.parse("0000$short-0000-1000-8000-00805f9b34fb")

    private val BATTERY_SERVICE = sig("180f")
    private val DIS_SERVICE = sig("180a")

    val BATTERY_LEVEL = CharId(BATTERY_SERVICE, sig("2a19"))
    val DIS_MODEL = CharId(DIS_SERVICE, sig("2a24"))
    val DIS_SERIAL = CharId(DIS_SERVICE, sig("2a25"))
    val DIS_FIRMWARE = CharId(DIS_SERVICE, sig("2a26"))
    val DIS_HARDWARE = CharId(DIS_SERVICE, sig("2a27"))
    val DIS_SOFTWARE = CharId(DIS_SERVICE, sig("2a28"))
}

/** One GATT read: the value, or null when it cannot be read. A seam for tests; [LINK_GATT_READ] in production. */
typealias GattRead = suspend (link: GattLink, ch: CharId) -> ByteArray?

/** [GattLink.read] on whatever link the platform gave (Android, BlueZ, the sim). */
val LINK_GATT_READ: GattRead = { link, ch -> link.readOrNull(ch) }

/** Leaves battery and DIS unknown. */
val NO_GATT_READ: GattRead = { _, _ -> null }
