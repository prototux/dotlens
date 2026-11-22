package net.prototux.nothingeven.platform.android.nav

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import net.prototux.nothingeven.core.providers.nav.Fix
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.PositionSource

/**
 * The phone's GPS through the platform `LocationManager` (no Google Play services, as the stack requires): a fix
 * every [INTERVAL_MS], starting with the last known one when it is recent. Needs ACCESS_FINE_LOCATION, asked by
 * the app while it is in the foreground (D9); without it the flow ends at once and Navigate says "No position".
 */
@SuppressLint("MissingPermission") // A missing permission is the SecurityException caught below.
class AndroidPositions(private val context: Context, private val log: (String) -> Unit) : PositionSource {
    private val manager: LocationManager? get() = context.getSystemService(LocationManager::class.java)

    override fun fixes(): Flow<Fix> = callbackFlow {
        val lm = manager
        if (lm == null || !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            log("navigate: GPS is off or missing")
            close()
            return@callbackFlow
        }
        val listener = LocationListener { location -> trySend(fixOf(location)) }
        try {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?.takeIf { System.currentTimeMillis() - it.time < RECENT_MS }
                ?.let { trySend(fixOf(it)) }
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, INTERVAL_MS, 0f, listener, Looper.getMainLooper())
        } catch (e: SecurityException) {
            log("navigate: no location permission")
            close()
            return@callbackFlow
        }
        awaitClose { lm.removeUpdates(listener) }
    }

    /** The newest position the phone knows, for a hand-off app that needs a start. */
    fun lastKnown(): LatLon? = try {
        manager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { LatLon(it.latitude, it.longitude) }
    } catch (_: SecurityException) {
        null
    }

    private fun fixOf(l: Location) = Fix(
        LatLon(l.latitude, l.longitude),
        speed = l.speed.toDouble().takeIf { l.hasSpeed() },
        bearing = l.bearing.toDouble().takeIf { l.hasBearing() },
        accuracy = l.accuracy.toDouble().takeIf { l.hasAccuracy() },
    )

    private companion object {
        const val INTERVAL_MS = 1_000L
        const val RECENT_MS = 30_000L
    }
}
