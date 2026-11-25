package net.prototux.nothingeven.core.providers.nav

import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult

/** How the user travels; each router names it its own way (OSRM profile, Valhalla costing). */
enum class TravelProfile { Foot, Bike, Car }

/**
 * One maneuver of a route in OSRM's vocabulary (project-osrm.org/docs/v5.24.0/api, `StepManeuver`): [type]
 * `depart`, `turn`, `roundabout`, `arrive`...; [modifier] `left`, `slight right`, `uturn`...; Valhalla's maneuver
 * types are mapped onto it. [location] is where the maneuver happens.
 */
data class RouteStep(
    val instruction: String,
    val type: String,
    val modifier: String,
    val street: String,
    val location: LatLon,
    /** Metres and seconds from this maneuver to the next. */
    val distance: Double,
    val duration: Double,
    /** Roundabout exit number, when the router gives one. */
    val exit: Int? = null,
)

/** [line] runs from the start to the destination; [distance] metres, [duration] seconds. */
class Route(val line: Polyline, val steps: List<RouteStep>, val distance: Double, val duration: Double) {
    init {
        require(steps.isNotEmpty()) { "a route without maneuvers" }
    }

    /** Metres from the start to each step's maneuver (v1 `Route.step_positions`). */
    val stepPositions: List<Double> by lazy { steps.map { line.locate(it.location).along } }
}

/** Turn-by-turn routing (OSRM or Valhalla, decision D28). */
interface RouterProvider : Provider {
    suspend fun route(from: LatLon, to: LatLon, profile: TravelProfile): ProviderResult<Route>

    companion object Kind : ProviderKind<RouterProvider>("router")
}
