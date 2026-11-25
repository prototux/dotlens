package net.prototux.nothingeven.core.providers.nav

import kotlinx.coroutines.flow.Flow

/** One position report; [speed] in m/s and [bearing] in degrees clockwise from north, when the source knows them. */
data class Fix(val position: LatLon, val speed: Double? = null, val bearing: Double? = null, val accuracy: Double? = null)

/**
 * Where the user is: the phone's GPS (Android `LocationManager`), gpsd on the desktop, a fixed point, or a
 * simulated walk. [fixes] runs until cancelled; it may end early when the source goes away.
 */
fun interface PositionSource {
    fun fixes(): Flow<Fix>
}
