package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.features.dashboard.DashboardFeature
import net.prototux.nothingeven.ui.dashboard.DashboardModel
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.DashboardInput
import net.prototux.nothingeven.ui.model.Parsed
import net.prototux.nothingeven.ui.model.WeatherLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardSourcesTest {
    @Test
    fun coordinatesAcceptADecimalCommaAndRejectOutOfRange() {
        assertEquals(Parsed.Ok(WeatherLocation(48.8566, 2.3522, "Paris")), DashboardInput.location(" Paris ", "48,8566", " 2.3522"))
        assertEquals(Parsed.Ok(WeatherLocation(-33.9, 151.2)), DashboardInput.location("", "-33.9", "151.2"))
        assertIs<Parsed.Bad>(DashboardInput.location("", "91", "0"))
        assertIs<Parsed.Bad>(DashboardInput.location("", "0", "-180.5"))
        assertIs<Parsed.Bad>(DashboardInput.location("", "north", "0"))
        assertIs<Parsed.Bad>(DashboardInput.location("", "48.8", ""))
    }

    @Test
    fun aPlaceNameAloneIsNotEnoughUntilGeocodingExists() {
        assertIs<Parsed.Bad>(DashboardInput.location("Paris", "", ""))
        assertEquals(Parsed.Ok(null), DashboardInput.location(" ", "", ""), "all blank clears the location")
    }

    @Test
    fun symbolsAreSplitUpperCasedAndDeduplicated() {
        assertEquals(
            Parsed.Ok(listOf("AAPL", "AIR.PA", "^GSPC", "BRK-B", "EURUSD=X")),
            DashboardInput.symbols("aapl, AIR.PA ^gspc\nBRK-B;EURUSD=X, aapl"),
        )
        assertEquals(Parsed.Ok(emptyList()), DashboardInput.symbols("  "))
        assertIs<Parsed.Bad>(DashboardInput.symbols("AAPL, $$$"))
        assertIs<Parsed.Bad>(DashboardInput.symbols("A".repeat(16)))
    }

    @Test
    fun theModelSavesGoodInputAndReportsBadInput() = runTest {
        val graph = FakeGraph()
        val model = DashboardModel(graph, backgroundScope)
        model.setWeatherLocation("Lyon", "45.76", "4.84")
        model.setStockSymbols("msft aapl")
        runCurrent()
        val d = graph.settings.settings.value.dashboard
        assertEquals(WeatherLocation(45.76, 4.84, "Lyon"), d.weather)
        assertEquals(listOf("MSFT", "AAPL"), d.stockSymbols)
        assertEquals(d.weather, model.state.value.weather)

        model.setWeatherLocation("", "200", "0")
        runCurrent()
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)
        assertEquals(WeatherLocation(45.76, 4.84, "Lyon"), graph.settings.settings.value.dashboard.weather, "kept on bad input")

        model.setWeatherLocation("", "", "")
        runCurrent()
        assertNull(graph.settings.settings.value.dashboard.weather)
        assertTrue(graph.devices.calls.isEmpty(), "editing settings never touches the glasses")
    }

    @Test
    fun symbolsPastTheGlassesSlotsAreFlagged() = runTest {
        val graph = FakeGraph()
        val model = DashboardModel(graph, backgroundScope)
        val symbols = (1..DashboardFeature.MAX_STOCKS + 2).map { "S$it" }
        model.setStockSymbols(symbols.joinToString(" "))
        runCurrent()
        assertEquals(symbols.takeLast(2), model.state.value.hiddenSymbols)
    }
}
