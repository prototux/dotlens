package net.prototux.nothingeven.platform.android.nav

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.Place
import net.prototux.nothingeven.core.providers.nav.TravelProfile

/** Start-navigation links of the hand-off apps, as plain strings (testable without Android). */
object NavLinks {
    val OSMAND_PACKAGES = listOf("net.osmand.plus", "net.osmand")
    val COMAPS_PACKAGES = listOf("app.comaps", "app.comaps.fdroid")

    /**
     * OsmAnd accepts `google.navigation:q=lat,lon` with coordinates only (github.com/osmandapp/OsmAnd/issues/2147).
     * The fallback when its AIDL service is not bound.
     */
    fun osmAnd(to: LatLon): String = "google.navigation:q=${to.lat},${to.lon}"

    /**
     * CoMaps' route API (comaps `libs/map/mwm_url.cpp`: host `route`, parameters in this order `sll`, `saddr`,
     * `dll`, `daddr`, `type`; scheme `comaps://` from `ge0/parser.hpp`). It needs a start, so without one the
     * destination is opened with `geo:` and the user starts the route there.
     */
    fun coMaps(from: LatLon?, to: Place, profile: TravelProfile): String {
        val name = encode(to.name)
        if (from == null) return "geo:${to.position.lat},${to.position.lon}?q=${to.position.lat},${to.position.lon}($name)"
        val type = when (profile) {
            TravelProfile.Foot -> "pedestrian"
            TravelProfile.Bike -> "bicycle"
            TravelProfile.Car -> "vehicle"
        }
        return "comaps://route?sll=${from.lat},${from.lon}&saddr=${encode(START_NAME)}" +
            "&dll=${to.position.lat},${to.position.lon}&daddr=$name&type=$type"
    }

    /** OsmAnd's `ApplicationMode` keys. */
    fun osmAndProfile(p: TravelProfile): String = when (p) {
        TravelProfile.Foot -> "pedestrian"
        TravelProfile.Bike -> "bicycle"
        TravelProfile.Car -> "car"
    }

    private const val START_NAME = "Start"

    /** Percent-encodes everything but unreserved characters (RFC 3986), as UTF-8. */
    fun encode(s: String): String = buildString {
        for (b in s.encodeToByteArray()) {
            val c = b.toInt() and 0xFF
            val unreserved = c in 0x30..0x39 || c in 0x41..0x5A || c in 0x61..0x7A || c.toChar() in "-._~"
            if (unreserved) append(c.toChar()) else append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
        }
    }

    private const val HEX = "0123456789ABCDEF"
}

/**
 * Opens a link in the first installed app of [packages]. From the background Android 10+ may refuse to start the
 * activity (background activity launch rules); that and a missing app both return false. Unverified on hardware.
 */
internal fun Context.openIn(link: String, packages: List<String>, log: (String) -> Unit): Boolean {
    for (pkg in packages) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            continue
        } catch (e: SecurityException) {
            log("navigate: $pkg refused the link: ${e.message}")
            return false
        }
    }
    log("navigate: none of $packages can open the link")
    return false
}
