package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.dashboard.DashboardModel
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.WidgetKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardModelTest {
    @Test
    fun evenCloudProvidersAreHiddenAndRefusedWhileTheSwitchIsOff() = runTest {
        val graph = FakeGraph()
        val model = DashboardModel(graph, backgroundScope)
        runCurrent()

        val weather = model.state.value.widgets.single { it.kind == WidgetKind.Weather }
        assertTrue(weather.choices.none { it.evenCloud })

        model.setProvider(WidgetKind.Weather, "even")
        runCurrent()
        assertEquals("open-meteo", graph.settings.settings.value.dashboard.widget(WidgetKind.Weather).provider)
    }

    @Test
    fun evenCloudProvidersNeedTheMasterSwitchAndTheDashboardToggle() = runTest {
        val graph = FakeGraph()
        graph.settings.settings.value = AppSettings().withEvenCloud(true)
        val model = DashboardModel(graph, backgroundScope)
        runCurrent()
        assertTrue(model.state.value.widgets.flatMap { it.choices }.none { it.evenCloud }, "dashboard toggle still off")

        graph.settings.settings.value = graph.settings.settings.value.withFeature(Feature.Dashboard) { it.copy(evenCloud = true) }
        runCurrent()
        model.setProvider(WidgetKind.News, "even")
        runCurrent()
        assertEquals("even", graph.settings.settings.value.dashboard.widget(WidgetKind.News).provider)
    }

    @Test
    fun widgetsToggleAndReorder() = runTest {
        val graph = FakeGraph()
        val model = DashboardModel(graph, backgroundScope)
        model.setEnabled(WidgetKind.Stocks, false)
        model.move(WidgetKind.Stocks, -1)
        model.move(WidgetKind.Calendar, -1)
        runCurrent()

        val widgets = model.state.value.widgets
        assertEquals(listOf(WidgetKind.Calendar, WidgetKind.Weather, WidgetKind.Stocks, WidgetKind.News), widgets.map { it.kind })
        assertFalse(widgets.single { it.kind == WidgetKind.Stocks }.settings.enabled)
    }

    @Test
    fun onlyOfferedRefreshIntervalsAreAccepted() = runTest {
        val graph = FakeGraph()
        val model = DashboardModel(graph, backgroundScope)
        model.setRefreshMinutes(7)
        model.setRefreshMinutes(30)
        runCurrent()
        assertEquals(30, model.state.value.refreshMinutes)
        assertEquals(1, graph.settings.updates)
    }

    @Test
    fun refreshNowGoesToTheDevicesAndAFailedSaveIsReported() = runTest {
        val graph = FakeGraph()
        val model = DashboardModel(graph, backgroundScope)
        model.refreshNow()
        runCurrent()
        assertEquals(listOf("refreshDashboard"), graph.devices.calls)

        graph.settings.failUpdates = true
        model.setEnabled(WidgetKind.News, false)
        runCurrent()
        assertEquals(Outcome.Failed("disk full"), model.state.value.actions.last?.outcome)
    }
}
