package net.prototux.dotlens.ui.apps

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.Capabilities
import net.prototux.dotlens.core.device.DashboardPort
import net.prototux.dotlens.core.device.EvenAiPort
import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.device.NotificationPort
import net.prototux.dotlens.core.device.SettingsPort
import net.prototux.dotlens.core.device.TeleprompterPort
import net.prototux.dotlens.core.device.TextPort
import net.prototux.dotlens.core.device.TranscribePort
import net.prototux.dotlens.core.device.TranslatePort
import net.prototux.dotlens.core.device.audio.MicPort
import net.prototux.dotlens.core.device.navigate.NavigationPort
import net.prototux.dotlens.core.device.notes.QuickNotePort
import net.prototux.dotlens.ui.FakeGraph
import net.prototux.dotlens.ui.graph.SessionApp
import net.prototux.dotlens.ui.model.Feature
import net.prototux.dotlens.ui.shell.Route
import net.prototux.dotlens.ui.shell.Tab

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

    @Test
    fun onTheG1OnlyTheAppsItsPortsAllowAreOffered() = runTest {
        val graph = FakeGraph()
        val model = AppsHubModel(graph, backgroundScope)
        graph.devices.capabilities.value =
            Capabilities(GlassesModel.G1, ports = setOf(
                TextPort, EvenAiPort, NotificationPort, SettingsPort, MicPort, TeleprompterPort, TranslatePort, TranscribePort, NavigationPort,
                DashboardPort, QuickNotePort,
            ))
        runCurrent()
        val offered = model.tiles.value.filter { it.supported }.map { it.route }
        assertEquals(setOf(Route.Conversate, Route.QuickList, Route.Terminal), AppsHubModel.ROUTES.toSet() - offered.toSet())
        assertEquals("Not available on these glasses", model.tiles.value.first { it.route == Route.Terminal }.status)
    }
}
