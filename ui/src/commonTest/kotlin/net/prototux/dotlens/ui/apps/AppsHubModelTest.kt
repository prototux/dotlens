package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.graph.SessionApp
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.shell.Route
import net.prototux.nothingeven.ui.shell.Tab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppsHubModelTest {
    @Test
    fun everyAppsTabScreenHasATileAndEveryTileAScreen() {
        // Plugins is the one Apps screen without a feature switch: the hub links to it below the tiles.
        val screens = Route.entries.filter { it.tab == Tab.Apps && !it.isRoot && it != Route.Plugins }
        assertEquals(screens.toSet(), AppsHubModel.ROUTES.toSet())
        assertEquals(AppsHubModel.ROUTES.size, AppsHubModel.ROUTES.toSet().size, "no app twice")
    }

    @Test
    fun aTileShowsItsFeatureSwitchAndARunningSession() = runTest {
        val graph = FakeGraph()
        val model = AppsHubModel(graph, backgroundScope)
        graph.settings.settings.value = graph.settings.settings.value.withFeature(Feature.Notes) { it.copy(enabled = false) }
        graph.apps.sessions.running.value = setOf(SessionApp.Translate)
        runCurrent()

        val tiles = model.tiles.value.associateBy { it.route }
        assertFalse(tiles.getValue(Route.Notes).enabled)
        assertEquals("Off in Settings", tiles.getValue(Route.Notes).status)
        assertTrue(tiles.getValue(Route.Translate).running)
        assertEquals("Running", tiles.getValue(Route.Translate).status)
        assertFalse(tiles.getValue(Route.Conversate).running)
    }
}
