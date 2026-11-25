package net.prototux.nothingeven.core.features.navigate

import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.nav.GeocoderProvider
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.Place
import net.prototux.nothingeven.core.providers.nav.PositionSource
import net.prototux.nothingeven.core.providers.nav.Route
import net.prototux.nothingeven.core.providers.nav.RouterProvider
import net.prototux.nothingeven.core.providers.nav.TravelProfile
import kotlin.time.Duration

/** Where a trip goes: an address to look up, or a known place (a favourite or recent with coordinates). */
sealed interface TripTarget {
    val label: String

    data class Query(val text: String) : TripTarget {
        override val label: String get() = text
    }

    data class Known(val place: Place) : TripTarget {
        override val label: String get() = place.name
    }

    companion object {
        /** A `name=destination` entry: coordinates are used as they are, anything else is looked up. */
        fun of(name: String, destination: String): TripTarget =
            LatLon.parse(destination)?.let { Known(Place(name, it)) } ?: Query(destination)
    }
}

/**
 * Finds the start and the destination and asks the router (v1 `native/navigation.py` `_run`, first half). The
 * start: [fixed] when set, else the first position within [fixTimeout], else [originDefault] looked up
 * (v1 tried `origin_default` before the GPS; a live position is the better start). [Plan.Failed.reason] goes to
 * the glasses as it is.
 */
class TripPlanner(
    private val geocoder: GeocoderProvider?,
    private val router: RouterProvider,
    private val positions: PositionSource?,
    private val fixed: LatLon?,
    private val originDefault: String,
    private val fixTimeout: Duration,
    private val profile: TravelProfile,
) {
    sealed interface Plan {
        data class Ready(val origin: LatLon, val destination: Place, val route: Route) : Plan
        data class Failed(val reason: String, val detail: String) : Plan
    }

    suspend fun plan(target: TripTarget): Plan {
        val origin = origin() ?: return Plan.Failed(NO_POSITION, "no fix, no fixed position and no origin_default")
        val destination = when (target) {
            is TripTarget.Known -> target.place
            is TripTarget.Query -> when (val r = geocode(target.text, origin)) {
                is ProviderResult.Failed -> return Plan.Failed(NO_DESTINATION, r.error.message)
                is ProviderResult.Ok -> r.value.firstOrNull() ?: return Plan.Failed(NO_DESTINATION, "'${target.text}' not found")
            }
        }
        return when (val r = router.route(origin, destination.position, profile)) {
            is ProviderResult.Ok -> Plan.Ready(origin, destination, r.value)
            is ProviderResult.Failed -> Plan.Failed(ROUTING_FAILED, r.error.message)
        }
    }

    private suspend fun origin(): LatLon? {
        fixed?.let { return it }
        positions?.let { p -> withTimeoutOrNull(fixTimeout) { p.fixes().firstOrNull() }?.let { return it.position } }
        if (originDefault.isBlank()) return null
        return (geocode(originDefault, null) as? ProviderResult.Ok)?.value?.firstOrNull()?.position
    }

    private suspend fun geocode(q: String, near: LatLon?): ProviderResult<List<Place>> =
        LatLon.parse(q)?.let { ProviderResult.Ok(listOf(Place(q, it))) }
            ?: geocoder?.search(q, near)
            ?: ProviderResult.Ok(emptyList())

    companion object {
        // v1's glasses messages.
        const val NO_POSITION = RoutedNavigation.NO_POSITION
        const val NO_DESTINATION = "Destination not found"
        const val ROUTING_FAILED = "Routing failed"
    }
}
