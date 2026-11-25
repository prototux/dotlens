package net.prototux.nothingeven.platform.desktop.ble

import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.ScanFilter

/**
 * Turns the device updates of one scan into adverts, each address at most once (g2cc fix 18).
 *
 * BlueZ describes one advertiser through several signals (InterfacesAdded, then PropertiesChanged as the
 * name, RSSI or UUIDs arrive), so updates are merged per object path and an address is reported the first
 * time its merged view matches the filter. A nameless first sighting therefore does not hide the device.
 * One tracker belongs to one flow collection, which consumes updates sequentially.
 */
internal class AdvertTracker(private val filter: ScanFilter, private val adapter: String) {
    private val seen = HashMap<String, Props>()
    private val reported = HashSet<BdAddr>()

    fun offer(update: DeviceUpdate): Advert? {
        if (!update.path.startsWith("$adapter/")) return null
        if (update.removed) {
            seen.remove(update.path)
            return null
        }
        val merged = seen[update.path].orEmpty() + update.props
        seen[update.path] = merged
        val advert = advertOf(merged) ?: return null
        if (advert.addr in reported || !filter.matches(advert)) return null
        reported += advert.addr
        return advert
    }
}
