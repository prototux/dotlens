package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.apps.navigate.NavigateModel
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Place
import net.prototux.nothingeven.ui.graph.SourceStatus
import net.prototux.nothingeven.ui.model.EndpointKind
import net.prototux.nothingeven.ui.model.NavSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NavigateModelTest {
    private val cafe = Place("Café", "1 Rue X", 48.85, 2.35)

    @Test
    fun aSearchKeepsItsResultsAndAFailedOneClearsThem() = runTest {
        val graph = FakeGraph()
        val model = NavigateModel(graph, backgroundScope)
        model.search("   ")
        runCurrent()
        assertTrue(graph.apps.navigate.calls.isEmpty(), "a blank search makes no request")

        graph.apps.navigate.found = Loaded.Ok(listOf(cafe))
        model.search("café ")
        runCurrent()
        assertEquals(listOf("search café"), graph.apps.navigate.calls)
        assertEquals(listOf(cafe), model.state.value.search.results)
        assertEquals(Outcome.Ok("1 found"), model.state.value.search.result)

        graph.apps.navigate.found = Loaded.Failed(Outcome.Failed("Nominatim: HTTP 503"))
        model.search("bar")
        runCurrent()
        assertTrue(model.state.value.search.results.isEmpty())
        assertEquals(Outcome.Failed("Nominatim: HTTP 503"), model.state.value.search.result)
    }

    @Test
    fun aSourceThisDeviceCannotUseIsRefusedWithItsReason() = runTest {
        val graph = FakeGraph()
        graph.apps.navigate.sources.value = mapOf(
            NavSource.Own to SourceStatus(true, true, "Ready"),
            NavSource.OsmAnd to SourceStatus(false, false, "Android only"),
            NavSource.CoMaps to SourceStatus(true, false, "Notification access not granted"),
        )
        val model = NavigateModel(graph, backgroundScope)
        runCurrent()
        model.setSource(NavSource.OsmAnd)
        runCurrent()
        assertEquals(NavSource.Own, graph.settings.settings.value.apps.navigate.source)
        assertEquals(Outcome.Failed("Android only"), model.state.value.actions.last?.outcome)

        model.setSource(NavSource.CoMaps)
        runCurrent()
        assertEquals(NavSource.CoMaps, graph.settings.settings.value.apps.navigate.source, "installed but not set up: pickable, setup shown")
        assertTrue(model.state.value.sources.first { it.source == NavSource.CoMaps }.steps.isNotEmpty())
    }

    @Test
    fun serverUrlsAreCheckedAndThePlaceSearchIsTheEndpointsCardsMapsUrl() = runTest {
        val graph = FakeGraph()
        val model = NavigateModel(graph, backgroundScope)
        model.setTileUrl("https://tiles.lan/{z}/{x}.png")
        model.setRouterUrl("osrm.lan")
        runCurrent()
        val n = graph.settings.settings.value.apps.navigate
        assertEquals("", n.tileUrl)
        assertEquals("", n.routerUrl)

        model.setRouterUrl(" http://osrm.lan:5000 ")
        model.setGeocoderUrl("https://nominatim.lan")
        runCurrent()
        assertEquals("http://osrm.lan:5000", graph.settings.settings.value.apps.navigate.routerUrl)
        assertEquals("https://nominatim.lan", graph.settings.settings.value.endpoint(EndpointKind.Maps).url)
        assertEquals("https://nominatim.lan", model.state.value.geocoderUrl)
    }

    @Test
    fun startingNeedsTheFeatureAndFavouritesToggle() = runTest {
        val graph = FakeGraph()
        val model = NavigateModel(graph, backgroundScope)
        model.setFavorite(cafe, true)
        runCurrent()
        assertEquals(listOf(cafe), model.state.value.favorites)
        model.start(cafe)
        runCurrent()
        assertEquals(listOf("start Café"), graph.apps.navigate.calls)
    }
}
