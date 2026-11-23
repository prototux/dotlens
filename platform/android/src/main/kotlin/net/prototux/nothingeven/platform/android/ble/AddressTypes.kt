package net.prototux.nothingeven.platform.android.ble

import net.prototux.nothingeven.core.link.BdAddr

/**
 * Which address type to dial when neither a scan nor a bond gave the stack a device handle. Android 13+ dials
 * `getRemoteDevice(address)` as a public address; a random static address (top two bits of the first octet set,
 * Core spec Vol 6 Part B §1.3.2.1) must be dialled with `getRemoteLeDevice(address, ADDRESS_TYPE_RANDOM)` or the
 * background connect never matches its adverts after a Bluetooth or phone restart (ring diagnosis cause 3). Only
 * for devices that may use one ([net.prototux.nothingeven.core.link.ConnectOpts.mayBeRandomStatic], the R1):
 * a public address can have the same top bits. No pairing file change.
 */
internal object AddressTypes {
    const val RANDOM_API = 33

    fun looksRandomStatic(addr: BdAddr): Boolean = (addr.value.substring(0, 2).toInt(16) and 0xC0) == 0xC0

    fun dialAsRandom(addr: BdAddr, mayBeRandomStatic: Boolean, sdk: Int): Boolean =
        mayBeRandomStatic && sdk >= RANDOM_API && looksRandomStatic(addr)
}
