package net.prototux.nothingeven.core.features.navigate

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.navigate.Destination
import net.prototux.nothingeven.core.device.navigate.NavigationPort
import net.prototux.nothingeven.core.device.navigate.NavigationRequest
import net.prototux.nothingeven.core.device.navigate.TurnSign
import net.prototux.nothingeven.core.features.FeatureState
import net.prototux.nothingeven.core.features.Harness
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.nav.GeocoderProvider
import net.prototux.nothingeven.core.providers.nav.Place
import net.prototux.nothingeven.core.providers.nav.RouterProvider
import net.prototux.nothingeven.core.providers.nav.TravelProfile
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class NavigateFeatureTest {
    private val port = FakeNavigationPort()
    private val router = FakeRouter { _, _ -> ProviderResult.Ok(TestRoute.route) }
    private val saved = mutableListOf<List<Pair<String, String>>>()
    private val handoff = FakeHandoff()
    private val feature = NavigateFeature(NavigateDeps(handoff = listOf(handoff), recents = { saved += it }))

    private fun TestScope.harness(vararg settings: Pair<String, SettingValue>): Harness {
        val providers = ProviderSet.Builder().add(RouterProvider, router).add(GeocoderProvider, FakeGeocoder()).build()
        val h = Harness(this, mapOf(NavigationPort to port), feature, providers = providers)
        h.config[NavigateFeature.ID] = mapOf(
            "location_source" to SettingValue.Text("fixed"),
            "fixed_lat" to SettingValue.Real(TestRoute.A.lat),
            "fixed_lon" to SettingValue.Real(TestRoute.A.lon),
            "favorites" to SettingValue.Pairs(listOf("Office" to "48.001,2.0015")),
            "minimap" to SettingValue.Flag(false),
            "overview_map" to SettingValue.Flag(false),
        ) + settings
        h.start()
        h.ready()
        assertEquals(FeatureState.Running, h.host.states.value[NavigateFeature.ID])
        return h
    }

    private fun TestScope.glasses(r: NavigationRequest) {
        port.requestFlow.tryEmit(r)
        runCurrent()
    }

    @Test
    fun aDestinationPickedOnTheGlassesIsRoutedAndGuided() = runTest {
        harness()
        glasses(NavigationRequest.DestinationsWanted)
        assertEquals(listOf(Destination("Office", favorite = true)), port.lists.single())

        glasses(NavigationRequest.DestinationPicked(0, "Office"))

        assertEquals(listOf("destinations", "start", "guidance"), port.calls)
        val g = port.guidance.single()
        assertEquals(TurnSign.Right, g.sign)
        assertEquals("110 m", g.distance)
        assertEquals("Turn right onto Rue B", g.road)
        assertEquals(listOf(TestRoute.A to TestRoute.C), router.calls)
        assertEquals(listOf("Office" to "48.001,2.0015"), saved.single())
        assertIs<NavigateStatus.Guiding>(feature.status.value)

        // Standing still repeats the same line: not sent again.
        advanceTimeBy(10.seconds)
        assertEquals(1, port.guidance.size)

        glasses(NavigationRequest.Exited)
        assertEquals(NavigateStatus.Idle, feature.status.value)
        advanceTimeBy(10.seconds)
        assertEquals(1, port.guidance.size)
    }

    @Test
    fun aSimulatedWalkFromThePhoneArrivesAndClosesTheScreen() = runTest {
        harness("location_source" to SettingValue.Text("simulate"), "simulate_speed_mps" to SettingValue.Real(50.0))
        feature.navigateTo("48.001,2.0015")
        runCurrent()

        advanceTimeBy(5.seconds + NavigateSession.ARRIVAL_HOLD)
        runCurrent()

        assertTrue(port.guidance.size >= 3, "${port.guidance.size} guidance frames")
        assertEquals(listOf("arrived", "stop"), port.calls.takeLast(2))
        assertEquals(NavigateStatus.Idle, feature.status.value)
    }

    @Test
    fun aTripIsPlannedAgainAfterALinkLoss() = runTest {
        val h = harness()
        feature.navigateTo("48.001,2.0015")
        runCurrent()
        assertEquals(1, router.calls.size)

        h.reconnect()

        assertEquals(2, router.calls.size)
        assertEquals(2, port.calls.count { it == "start" })
    }

    @Test
    fun aDestinationThatCannotBeFoundShowsTheErrorOnTheGlasses() = runTest {
        harness()
        feature.navigateTo("nowhere")
        runCurrent()

        assertEquals(listOf(TripPlanner.NO_DESTINATION), port.errors)
        assertEquals(TripPlanner.NO_DESTINATION, assertIs<NavigateStatus.Failed>(feature.status.value).reason)
    }

    @Test
    fun withOsmAndTheTripIsHandedOffAndItsGuidanceMirrored() = runTest {
        harness("app" to SettingValue.Text("osmand"))
        feature.navigateTo("48.001,2.0015")
        runCurrent()
        assertEquals(listOf(TestRoute.C to TravelProfile.Foot), handoff.asked.map { it.first.position to it.second })
        assertTrue(router.calls.isEmpty())

        handoff.updates.emit(NavUpdate.Step(TurnSign.Left, 240.0, ""))
        runCurrent()
        handoff.updates.emit(NavUpdate.Ended)
        runCurrent()

        assertEquals(listOf("start", "guidance", "stop"), port.calls)
        assertEquals("240 m", port.guidance.single().distance)
    }

    @Test
    fun anotherAppsGuidanceIsIgnoredWhileWeRouteOurselves() = runTest {
        harness()
        handoff.updates.emit(NavUpdate.Step(TurnSign.Left, 240.0, ""))
        runCurrent()
        assertTrue(port.calls.isEmpty())
    }

    class FakeHandoff : HandoffApp {
        override val id = "osmand"
        val updates = MutableSharedFlow<NavUpdate>(extraBufferCapacity = 8)
        val asked = mutableListOf<Pair<Place, TravelProfile>>()

        override fun guidance(): Flow<NavUpdate> = updates

        override suspend fun navigate(to: Place, profile: TravelProfile): Boolean {
            asked += to to profile
            return true
        }

        override suspend fun stop() {}
    }
}
