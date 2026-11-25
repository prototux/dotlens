package net.prototux.nothingeven.platform.android.ble

import net.prototux.nothingeven.core.link.BdAddr

/**
 * The device handles the scans of this process saw, by address (release review, unverified on hardware).
 * Android 13+ dials with the address type (public or random) held in the handle. A scan result's handle carries
 * the type the radio read; `getRemoteDevice(address)` assumes public, and an unbonded device's type is forgotten
 * when the Bluetooth stack restarts (Bluetooth off and on, a reboot). If the G2 or R1 use random addresses, only
 * a scanned handle reconnects after such a restart. At most [capacity] entries, the oldest sighting dropped.
 */
internal class ScannedDevices<D : Any>(private val capacity: Int = 16) {
    private val byAddr = object : LinkedHashMap<BdAddr, D>(capacity, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<BdAddr, D>?): Boolean = size > capacity
    }

    /** The newest sighting wins (the handle is replaced, its place moves to the newest). */
    @Synchronized
    fun saw(addr: BdAddr, device: D) {
        byAddr.remove(addr)
        byAddr[addr] = device
    }

    @Synchronized
    operator fun get(addr: BdAddr): D? = byAddr[addr]
}
