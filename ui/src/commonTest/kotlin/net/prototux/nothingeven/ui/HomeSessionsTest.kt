package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.SessionApp
import net.prototux.nothingeven.ui.home.HomeModel
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.WidgetKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class HomeSessionsTest {
    private fun connected() = FakeGraph().apply {
        devices.pairing.value = pairing()
        devices.glasses.value = GlassesStatus(
            links = mapOf(Lens.Left to LinkState.Ready, Lens.Right to LinkState.Ready),
            battery = mapOf(Lens.Left to 64, Lens.Right to 58),
        )
    }

    @Test
    fun startAndStopGoThroughTheSessionsAndShowAsRunning() = runTest {
        val graph = connected()
        val model = HomeModel(graph, backgroundScope)
        runCurrent()
        model.start(SessionApp.Translate)
        runCurrent()
        assertEquals(listOf("start Translate"), graph.apps.sessions.calls)
        assertEquals(setOf(SessionApp.Translate), model.state.value.sessions.running)

        model.stop(SessionApp.Translate)
        runCurrent()
        assertTrue(model.state.value.sessions.running.isEmpty())
    }

    @Test
    fun aStartIsRefusedWithoutGlassesOrWithTheFeatureOff() = runTest {
        val graph = FakeGraph()
        val model = HomeModel(graph, backgroundScope)
        runCurrent()
        model.start(SessionApp.Conversate)
        runCurrent()
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)

        val on = connected()
        on.settings.settings.value = on.settings.settings.value.withFeature(Feature.Translate) { it.copy(enabled = false) }
        val model2 = HomeModel(on, backgroundScope)
        runCurrent()
        assertTrue(SessionApp.Translate in model2.state.value.sessions.off)
        model2.start(SessionApp.Translate)
        runCurrent()
        assertTrue(on.apps.sessions.calls.isEmpty(), "nothing reached the glasses: ${on.apps.sessions.calls}")
        assertTrue(graph.apps.sessions.calls.isEmpty())
    }

    @Test
    fun theOngoingCardsCarryTheScriptAndTheTurn() = runTest {
        val graph = connected()
        graph.apps.sessions.running.value = setOf(SessionApp.Teleprompt)
        graph.apps.teleprompt.showing.value = "Keynote"
        val model = HomeModel(graph, backgroundScope)
        runCurrent()
        assertEquals("Keynote", model.state.value.sessions.detail(SessionApp.Teleprompt))
    }

    @Test
    fun thePreviewListsTheEnabledWidgetsInOrderAndTheLowerLens() = runTest {
        val graph = connected()
        graph.settings.settings.value = graph.settings.settings.value.let { s ->
            s.copy(dashboard = s.dashboard.update(WidgetKind.News) { it.copy(enabled = false) })
        }
        val model = HomeModel(graph, backgroundScope)
        runCurrent()
        val expected = graph.settings.settings.value.dashboard.widgets.filter { it.enabled }.map { it.kind.label }
        assertEquals(expected, model.state.value.widgets)
        assertTrue(WidgetKind.News.label !in model.state.value.widgets)
        assertEquals(58, model.state.value.battery)
    }
}
