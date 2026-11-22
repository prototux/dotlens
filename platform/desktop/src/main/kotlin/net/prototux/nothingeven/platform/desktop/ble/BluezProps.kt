package net.prototux.nothingeven.platform.desktop.ble

import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.CharId
import kotlin.uuid.Uuid

internal fun Props.string(key: String): String? = this[key] as? String
internal fun Props.bool(key: String): Boolean? = this[key] as? Boolean

/** RSSI arrives as an int16, MTU as a uint16; both are [Number]s. */
internal fun Props.int(key: String): Int? = (this[key] as? Number)?.toInt()

internal fun Props.strings(key: String): List<String> = when (val v = this[key]) {
    is List<*> -> v.filterIsInstance<String>()
    is Array<*> -> v.filterIsInstance<String>()
    else -> emptyList()
}

/** `ay` values may come back as a ByteArray or as a list of Bytes depending on how they were nested. */
internal fun Props.bytes(key: String): ByteArray? = when (val v = this[key]) {
    is ByteArray -> v
    is List<*> -> v.filterIsInstance<Byte>().takeIf { it.size == v.size }?.toByteArray()
    else -> null
}

/**
 * The advert a device object currently describes, or null when it has no address or no RSSI.
 * BlueZ only sets RSSI while the device is being seen by a running discovery, so a cached
 * device object from an earlier session (no RSSI) is not reported as found.
 */
internal fun advertOf(p: Props): Advert? {
    val addr = p.string("Address")?.let { BdAddr.parse(it) } ?: return null
    val rssi = p.int("RSSI") ?: return null
    return Advert(addr, p.string("Name"), rssi, p.strings("UUIDs").mapNotNull { Uuid.parseOrNull(it) }.toSet())
}

/** The device object for [addr] under [adapter], if BlueZ knows it. */
internal fun ObjectTree.devicePath(adapter: String, addr: BdAddr): String? =
    entries.firstOrNull { (path, ifaces) ->
        path.startsWith("$adapter/") && ifaces[Bluez.DEVICE]?.string("Address")?.let { BdAddr.parse(it) } == addr
    }?.key

/**
 * Maps each characteristic BlueZ resolved under [device] to its object path. The adapter resolves by UUID
 * (ATT handles drift between firmwares). Paths are visited in sorted order so a duplicated UUID resolves
 * to the same (lowest) path every time.
 */
internal fun gattTable(tree: ObjectTree, device: String): Map<CharId, String> {
    val prefix = "$device/"
    val serviceUuid = tree.entries
        .filter { it.key.startsWith(prefix) }
        .mapNotNull { (path, ifaces) -> ifaces[Bluez.GATT_SERVICE]?.string("UUID")?.let { Uuid.parseOrNull(it) }?.let { path to it } }
        .toMap()
    val table = LinkedHashMap<CharId, String>()
    for (path in tree.keys.filter { it.startsWith(prefix) }.sorted()) {
        val ch = tree.getValue(path)[Bluez.GATT_CHAR] ?: continue
        val service = ch.string("Service")?.let(serviceUuid::get) ?: continue
        val uuid = ch.string("UUID")?.let { Uuid.parseOrNull(it) } ?: continue
        table.putIfAbsent(CharId(service, uuid), path)
    }
    return table
}
