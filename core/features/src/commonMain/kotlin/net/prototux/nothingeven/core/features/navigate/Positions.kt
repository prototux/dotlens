package net.prototux.nothingeven.core.features.navigate

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import net.prototux.nothingeven.core.providers.nav.Fix
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.PositionSource
import net.prototux.nothingeven.core.providers.nav.Route
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Standing still at [at] (`location_source = "fixed"`): guidance without moving, as v1 did. */
class FixedPosition(private val at: LatLon, private val every: Duration = 2.seconds) : PositionSource {
    override fun fixes(): Flow<Fix> = flow {
        while (true) {
            emit(Fix(at, speed = 0.0))
            delay(every)
        }
    }
}

/**
 * Walking [route] at [speed] m/s, one fix per [tick] (`location_source = "simulate"`), then standing at the end.
 * Ported from evenapp v1 `backends/routing.py` `simulated_positions`.
 */
class SimulatedWalk(private val route: Route, private val speed: Double, private val tick: Duration = 1.seconds) : PositionSource {
    override fun fixes(): Flow<Fix> = flow {
        val line = route.line
        var along = 0.0
        while (along < line.length) {
            emit(Fix(line.pointAt(along), speed = speed, bearing = line.bearingAt(along)))
            delay(tick)
            along += speed * tick.inWholeMilliseconds / 1000.0
        }
        while (true) {
            emit(Fix(line.points.last(), speed = 0.0))
            delay(tick)
        }
    }
}
