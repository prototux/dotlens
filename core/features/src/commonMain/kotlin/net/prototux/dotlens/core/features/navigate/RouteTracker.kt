package net.prototux.nothingeven.core.features.navigate

import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.Route

/**
 * Where the user is on a [Route], one fix at a time. Ported from evenapp v1 `native/navigation.py` `_run`:
 * more than [offRouteM] from the line for [OFF_ROUTE_FIXES] fixes in a row asks for a reroute, under
 * [ARRIVE_M] from the end is arrival, and the next maneuver is the first one more than [PASSED_M] ahead.
 */
class RouteTracker(val route: Route, private val offRouteM: Double) {
    sealed interface Result {
        /** [step] indexes [Route.steps]; distances in metres. */
        data class OnRoute(val step: Int, val toTurn: Double, val remaining: Double, val along: Double) : Result

        data class OffRoute(val reroute: Boolean) : Result

        data object Arrived : Result
    }

    private var offFixes = 0

    fun update(p: LatLon): Result {
        val at = route.line.locate(p)
        if (at.offRoute > offRouteM) {
            offFixes++
            val reroute = offFixes >= OFF_ROUTE_FIXES
            if (reroute) offFixes = 0
            return Result.OffRoute(reroute)
        }
        offFixes = 0
        val remaining = (route.line.length - at.along).coerceAtLeast(0.0)
        if (remaining < ARRIVE_M) return Result.Arrived
        val positions = route.stepPositions
        val next = positions.indexOfFirst { it > at.along + PASSED_M }.takeIf { it >= 0 } ?: route.steps.lastIndex
        return Result.OnRoute(next, (positions[next] - at.along).coerceAtLeast(0.0), remaining, at.along)
    }

    companion object {
        const val OFF_ROUTE_FIXES = 3
        const val ARRIVE_M = 15.0
        const val PASSED_M = 3.0
    }
}
