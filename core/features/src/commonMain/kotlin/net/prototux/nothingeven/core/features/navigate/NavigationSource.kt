package net.prototux.nothingeven.core.features.navigate

import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.device.navigate.TurnSign
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.Place
import net.prototux.nothingeven.core.providers.nav.Polyline
import net.prototux.nothingeven.core.providers.nav.TravelProfile
import kotlin.time.Duration

/** What a guidance source reports, whoever routes (our router, OsmAnd, CoMaps). */
sealed interface NavUpdate {
    /**
     * The next maneuver, [toTurn] metres ahead. Null fields are unknown to the source: OsmAnd's AIDL updates carry
     * no street, CoMaps' notification no remaining distance or time. [map] is set when we route ourselves.
     */
    data class Step(
        val sign: TurnSign,
        val toTurn: Double,
        val road: String,
        val remaining: Double? = null,
        val timeLeft: Duration? = null,
        val speed: Double? = null,
        val map: MapView? = null,
        /** The source's own distance line ("500 m", localized by CoMaps), shown instead of [toTurn] formatted. */
        val distanceText: String? = null,
    ) : NavUpdate

    data object Rerouting : NavUpdate

    data object Arrived : NavUpdate

    /** The source stopped guiding without arriving (the app's navigation was closed). */
    data object Ended : NavUpdate

    /** [reason] is short enough for the glasses ("No position"). */
    data class Failed(val reason: String) : NavUpdate
}

/** Where to draw: our route's line, the user on it and the direction of travel (degrees clockwise from north). */
class MapView(val route: Polyline, val position: LatLon, val heading: Double)

/** A stream of guidance; [guidance] completes when the trip is over. */
fun interface NavigationSource {
    fun guidance(): Flow<NavUpdate>
}

/**
 * A navigation app that does the routing while we mirror its guidance (D28: OsmAnd, CoMaps). [guidance] runs
 * for as long as the feature does: it reports [NavUpdate.Step]s whenever the app navigates, whoever started it,
 * and [NavUpdate.Ended] when it stops.
 */
interface HandoffApp : NavigationSource {
    /** `osmand` or `comaps`, as `[navigation] app` names it. */
    val id: String

    /** Asks the app to navigate to [to]; false when it could not be asked (not installed, not allowed). */
    suspend fun navigate(to: Place, profile: TravelProfile): Boolean

    /** Best effort: not every app can be told to stop. */
    suspend fun stop()
}
