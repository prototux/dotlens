package net.prototux.dotlens.core.features.navigate

import kotlin.math.max
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.nav.Fix
import net.prototux.dotlens.core.providers.nav.LatLon
import net.prototux.dotlens.core.providers.nav.PositionSource
import net.prototux.dotlens.core.providers.nav.Route
import net.prototux.dotlens.core.providers.nav.RouterProvider
import net.prototux.dotlens.core.providers.nav.TravelProfile

/**
 * Guidance from our own router: steps along [first] from [positions], a reroute from where the user is after
 * [RouteTracker.OFF_ROUTE_FIXES] off-route fixes (a failed reroute keeps the old route and tries again), and
 * arrival. Ported from evenapp v1 `native/navigation.py` `_run`. [positions] gets the route so a simulated
 * walk can follow it.
 */
class RoutedNavigation(
    private val first: Route,
    private val destination: LatLon,
    private val router: RouterProvider,
    private val profile: TravelProfile,
    private val positions: (Route) -> PositionSource,
    private val offRouteM: Double,
    private val leftHandTraffic: Boolean,
    private val log: (String) -> Unit = {},
) : NavigationSource {
    private sealed interface Leg {
        data object Arrived : Leg
        data object PositionsEnded : Leg
        class Reroute(val from: LatLon) : Leg
    }

    override fun guidance(): Flow<NavUpdate> = flow {
        var route = first
        var reroutes = 0
        while (true) {
            val tracker = RouteTracker(route, offRouteM)
            var leg: Leg = Leg.PositionsEnded
            // Follows the fixes until arrival or a reroute; the steps go out on the way (same coroutine).
            positions(route).fixes().firstOrNull { fix ->
                when (val r = tracker.update(fix.position)) {
                    is RouteTracker.Result.OnRoute -> {
                        reroutes = 0
                        emit(step(route, r, fix))
                        false
                    }
                    is RouteTracker.Result.OffRoute -> r.reroute.also { if (it) leg = Leg.Reroute(fix.position) }
                    RouteTracker.Result.Arrived -> {
                        leg = Leg.Arrived
                        true
                    }
                }
            }
            when (val l = leg) {
                Leg.Arrived -> {
                    emit(NavUpdate.Arrived)
                    return@flow
                }
                Leg.PositionsEnded -> {
                    emit(NavUpdate.Failed(NO_POSITION))
                    return@flow
                }
                is Leg.Reroute -> {
                    emit(NavUpdate.Rerouting)
                    // Off any road, or with the router down, every few fixes would ask again for the whole trip.
                    delay(REROUTE_WAIT * reroutes.coerceAtMost(MAX_REROUTE_WAITS))
                    reroutes++
                    when (val r = router.route(l.from, destination, profile)) {
                        is ProviderResult.Ok -> route = r.value
                        is ProviderResult.Failed -> log("navigate: reroute failed, keeping the route: ${r.error.message}")
                    }
                }
            }
        }
    }

    private fun step(route: Route, r: RouteTracker.Result.OnRoute, fix: Fix): NavUpdate.Step {
        val s = route.steps[r.step]
        return NavUpdate.Step(
            sign = Maneuvers.sign(s.type, s.modifier, leftHandTraffic),
            toTurn = r.toTurn,
            road = s.instruction.ifBlank { s.street },
            remaining = r.remaining,
            // v1: the route's duration scaled by the distance left.
            timeLeft = (route.duration * r.remaining / max(route.distance, 1.0)).seconds,
            speed = fix.speed,
            // The line's direction is steadier than a walker's GPS track.
            map = MapView(route.line, fix.position, route.line.bearingAt(r.along)),
        )
    }

    companion object {
        const val NO_POSITION = "No position"

        /** Ours: added per reroute that did not bring the user back on a route, up to [MAX_REROUTE_WAITS] times. */
        val REROUTE_WAIT = 10.seconds
        const val MAX_REROUTE_WAITS = 6
    }
}
