package net.prototux.dotlens.platform.android.companion

import net.prototux.dotlens.core.link.BdAddr

/** One device filter of a companion association request, as data; [AndroidCompanion] builds the framework object. */
sealed interface FilterSpec {
    /**
     * `BluetoothLeDeviceFilter` on a `ScanFilter` with this address. The public `ScanFilter.Builder.setDeviceAddress`
     * takes no address type and assumes a public one, which is why a name or bond filter goes along with it.
     */
    data class LeAddress(val address: String) : FilterSpec

    /** `BluetoothLeDeviceFilter.setNamePattern`: the advertised name must match [pattern]. */
    data class LeName(val pattern: String) : FilterSpec

    /**
     * `BluetoothDeviceFilter.setAddress`. With `setSingleDevice(true)` "bonded devices are also searched among"
     * (AssociationRequest.isSingleDevice), so a bonded device is found even while connected and not advertising.
     */
    data class BondedAddress(val address: String) : FilterSpec
}

/**
 * D50: what the companion dialog looks for. The dialog lists a device that matches any of the filters (AOSP's
 * discovery service; the public reference only says "devices matching the given filter"), and [AndroidCompanion]
 * checks the address of the device the user picked against the pairing, so a broad filter cannot associate
 * another device.
 */
object CompanionFilters {
    /**
     * The glasses' right lens, not bonded (g2cc fix 9): by address, and by its advertised name in case its address
     * is not public (the G2's type is unknown, I115). The name is `Even G2_<pair key>_R_<last three octets of its
     * own address>` (v1 Scanner, see `Discovery`).
     */
    fun glasses(rightLens: BdAddr): List<FilterSpec> =
        listOf(FilterSpec.LeAddress(rightLens.value), FilterSpec.LeName(rightLensName(rightLens)))

    /**
     * Case-insensitive, anchored: `Even G2_32_R_D4DE80` for `02:00:00:D4:DE:80`. A G1's
     * name does not carry its address, so any right G1 arm is listed; the picked address is checked against the pairing.
     */
    fun rightLensName(addr: BdAddr): String = "(?i)^Even (G2_[^_]+_R_${addr.value.takeLast(8).replace(":", "")}|G1_[^_]+_R_[^_]+)$"

    /**
     * The R1 ring, bonded since D49: among the bonded devices (its address may be random static, I115, which an
     * LE address filter cannot say), else by its adverts.
     */
    fun ring(ring: BdAddr): List<FilterSpec> = listOf(FilterSpec.BondedAddress(ring.value), FilterSpec.LeAddress(ring.value))
}
