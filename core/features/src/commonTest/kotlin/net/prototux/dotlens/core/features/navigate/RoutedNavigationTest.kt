package net.prototux.dotlens.core.features.navigate

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.navigate.TurnSign
import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.nav.LatLon
import net.prototux.dotlens.core.providers.nav.Place
import net.prototux.dotlens.core.providers.nav.TravelProfile
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class RoutedNavigationTest {
    private val offPath = LatLon(48.002, 2.0005)

    // One walk for the whole trip: a reroute keeps reading the same GPS (a new track per route would restart it).
    private fun navigation(track: List<LatLon>, router: FakeRouter = FakeRouter()): RoutedNavigation {
        val walk = FakeTrack(track)
        return RoutedNavigation(TestRoute.route, TestRoute.C, router, TravelProfile.Foot, { walk }, offRouteM = 45.0, leftHandTraffic = false)
    }

    private fun near(want: Double, got: Double?, slack: Double = 2.0) = assertTrue(got != null && abs(want - got) < slack, "want ~$want, got $got")

    @Test
    fun aWalkAlongTheRouteStepsThroughTheTurnsThenReroutesAndArrives() = runTest {
        val router = FakeRouter()
        val track = listOf(
            LatLon(48.00009, 2.0), // 10 m up Rue A
            LatLon(48.0005, 2.0), // halfway to the turn
            LatLon(48.001, 2.00067), // 50 m along Rue B
            offPath, offPath, offPath, // wandered 110 m north
            LatLon(48.0015, 2.001), // on the new route
            TestRoute.C,
        )
        val updates = navigation(track, router).guidance().toList()

        assertEquals(
            listOf("Step", "Step", "Step", "Rerouting", "Step", "Arrived"),
            updates.map { it::class.simpleName },
        )
        val steps = updates.filterIsInstance<NavUpdate.Step>()
        assertEquals(TurnSign.Right, steps[0].sign)
        assertEquals("Turn right onto Rue B", steps[0].road)
        near(101.0, steps[0].toTurn)
        near(56.0, steps[1].toTurn)
        near(212.0, steps[0].remaining)
        // v1's estimate: the route's 160 s scaled by the distance left.
        near(160.0 * 212.0 / 223.0, steps[0].timeLeft?.inWholeMilliseconds?.div(1000.0), slack = 2.0)
        assertEquals(TurnSign.Straight, steps[2].sign) // the arrival maneuver
        near(62.0, steps[2].toTurn)
        assertEquals(listOf(offPath to TestRoute.C), router.calls)
        assertEquals("Arrive at destination", steps[3].road)
        // Heading along Rue A is north, along Rue B east.
        near(0.0, steps[0].map?.heading)
        near(90.0, steps[2].map?.heading)
    }

    @Test
    fun twoOffRouteFixesDoNotReroute() = runTest {
        val router = FakeRouter()
        val updates = navigation(listOf(offPath, offPath, LatLon(48.0005, 2.0), offPath, offPath), router).guidance().toList()
        assertTrue(router.calls.isEmpty())
        assertEquals(listOf("Step", "Failed"), updates.map { it::class.simpleName })
    }

    @Test
    fun aFailedRerouteKeepsTheRouteAndTriesAgain() = runTest {
        val router = FakeRouter { _, _ -> ProviderResult.Failed(ProviderError.Network("down")) }
        val updates = navigation(List(6) { offPath } + TestRoute.C, router).guidance().toList()
        assertEquals(2, router.calls.size)
        assertEquals(listOf("Rerouting", "Rerouting", "Arrived"), updates.map { it::class.simpleName })
    }

    @Test
    fun leftHandTrafficTurnsRoundaboutsClockwise() {
        assertEquals(TurnSign.RoundaboutLeftCcw, Maneuvers.sign("roundabout", "left"))
        assertEquals(TurnSign.RoundaboutLeftCw, Maneuvers.sign("roundabout", "left", leftHandTraffic = true))
        assertEquals(TurnSign.SharpLeft, Maneuvers.sign("end of road", "sharp left")) // falls back to a turn
        assertEquals(TurnSign.Merge, Maneuvers.sign("on ramp", "slight right")) // falls back to the type
        assertEquals(TurnSign.Straight, Maneuvers.sign("notification", "")) // unknown
        assertEquals(TurnSign.Depart, Maneuvers.sign("Depart", ""))
    }

    @Test
    fun thePlannerUsesTheFixedStartAndLooksTheDestinationUp() = runTest {
        val router = FakeRouter { _, _ -> ProviderResult.Ok(TestRoute.route) }
        val geocoder = FakeGeocoder(mapOf("Rue B" to Place("Rue B, Paris", TestRoute.C)))
        val planner = TripPlanner(geocoder, router, positions = null, fixed = TestRoute.A, originDefault = "", fixTimeout = 5.seconds, profile = TravelProfile.Foot)

        val plan = assertIs<TripPlanner.Plan.Ready>(planner.plan(TripTarget.Query("Rue B")))
        assertEquals(TestRoute.A, plan.origin)
        assertEquals("Rue B, Paris", plan.destination.name)
        assertEquals(listOf(TestRoute.A to TestRoute.C), router.calls)

        val missing = assertIs<TripPlanner.Plan.Failed>(planner.plan(TripTarget.Query("nowhere")))
        assertEquals(TripPlanner.NO_DESTINATION, missing.reason)
    }

    @Test
    fun thePlannerWaitsForAFixThenFallsBackToTheDefaultOrigin() = runTest {
        val router = FakeRouter { _, _ -> ProviderResult.Ok(TestRoute.route) }
        val gps = TripPlanner(null, router, FakeTrack(listOf(TestRoute.B)), null, "", 5.seconds, TravelProfile.Foot)
        assertEquals(TestRoute.B, assertIs<TripPlanner.Plan.Ready>(gps.plan(TripTarget.Known(Place("C", TestRoute.C)))).origin)

        val noFix = TripPlanner(null, router, FakeTrack(emptyList()), null, "48.0,2.0", 5.seconds, TravelProfile.Foot)
        assertEquals(TestRoute.A, assertIs<TripPlanner.Plan.Ready>(noFix.plan(TripTarget.of("C", "48.001,2.0015"))).origin)

        val nothing = TripPlanner(null, router, null, null, "", 5.seconds, TravelProfile.Foot)
        assertEquals(TripPlanner.NO_POSITION, assertIs<TripPlanner.Plan.Failed>(nothing.plan(TripTarget.Query("x"))).reason)
    }

    @Test
    fun aSimulatedWalkReachesTheEnd() = runTest {
        val fixes = SimulatedWalk(TestRoute.route, speed = 50.0).fixes()
            .transformWhile { emit(it.position); it.speed != 0.0 }
            .toList()
        assertEquals(TestRoute.A, fixes.first())
        assertEquals(TestRoute.C, fixes.last())
        assertEquals(6, fixes.size) // 0, 50, 100, 150, 200 m, then standing at the end
    }

    @Test
    fun reroutesThatDoNotHelpWaitLongerEachTime() = runTest {
        val at = mutableListOf<Long>()
        val router = FakeRouter { _, _ ->
            at += testScheduler.currentTime / 1000
            ProviderResult.Failed(ProviderError.Network("down"))
        }
        navigation(List(12) { offPath } + TestRoute.C, router).guidance().toList()
        assertEquals(listOf(0L, 10L, 30L, 60L), at)
    }
}
