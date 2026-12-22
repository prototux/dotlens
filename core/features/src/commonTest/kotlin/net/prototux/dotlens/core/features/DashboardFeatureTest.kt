package net.prototux.dotlens.core.features

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.CalendarItem
import net.prototux.dotlens.core.device.DashboardPort
import net.prototux.dotlens.core.device.DashboardWidget
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.features.dashboard.DashboardFeature
import net.prototux.dotlens.core.features.dashboard.WidgetKind
import net.prototux.dotlens.core.features.dashboard.WidgetStatus
import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.ProviderSet
import net.prototux.dotlens.core.providers.calendar.CalendarEvent
import net.prototux.dotlens.core.providers.calendar.CalendarProvider
import net.prototux.dotlens.core.providers.news.NewsProvider
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.stocks.StocksProvider
import net.prototux.dotlens.core.providers.weather.WeatherProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class DashboardFeatureTest {
    private val port = FakeDashboard()
    private val weather = FakeWeather()
    private val meeting = CalendarEvent("Meeting", T0 + 1.hours, T0 + 2.hours, "Room 1", allDay = false)
    private val calendar = FakeCalendar(ProviderResult.Ok(listOf(meeting)))
    private val feature = DashboardFeature()

    private fun TestScope.harness(
        providers: ProviderSet = ProviderSet.Builder()
            .add(WeatherProvider, weather).add(CalendarProvider, calendar)
            .add(StocksProvider, FakeStocks()).add(NewsProvider, FakeNews()).build(),
    ) = Harness(this, mapOf(DashboardPort to port), feature, providers = providers)

    private fun kinds() = port.pushes.map { it.single()::class.simpleName }

    @Test
    fun aConnectClearsThenPushesEachWidgetOnItsOwn() = runTest {
        val h = harness()
        h.start()
        h.ready()

        assertEquals(1, port.clears)
        assertEquals(listOf("Weather", "Calendar", "Stocks", "News"), kinds())
        assertEquals(DashboardWidget.Weather(12.3, "Rain", "Paris"), port.pushes[0].single())
        assertEquals(
            DashboardWidget.Calendar(listOf(CalendarItem("Meeting", meeting.start, meeting.end, "Room 1"))),
            port.pushes[1].single(),
        )
        val status = feature.status.value
        assertEquals(PortResult.Ok, status.cleared)
        assertIs<WidgetStatus.Shown>(status.widgets[WidgetKind.News])
        assertIs<WidgetStatus.Placeholder>(status.widgets[WidgetKind.QuickList])
    }

    @Test
    fun unchangedDataIsNotPushedAgainOnTheSchedule() = runTest {
        val h = harness()
        h.start()
        h.ready()
        testScheduler.advanceTimeBy(301.seconds)
        assertEquals(2, weather.calls)
        assertEquals(4, port.pushes.size)

        weather.temperature = 15.0
        testScheduler.advanceTimeBy(300.seconds)
        assertEquals(3, weather.calls)
        assertEquals(listOf("Weather", "Calendar", "Stocks", "News", "Weather"), kinds())
    }

    @Test
    fun anUnsupportedWidgetIsNotFetchedAgainUntilTheNextConnect() = runTest {
        port.answer = { if (it is DashboardWidget.Weather) PortResult.Unsupported else PortResult.Ok }
        val h = harness()
        h.start()
        h.ready()
        testScheduler.advanceTimeBy(301.seconds)
        assertEquals(1, weather.calls)
        assertEquals(WidgetStatus.Unsupported, feature.status.value.widgets[WidgetKind.Weather])
        assertEquals(2, calendar.calls)

        h.reconnect()
        assertEquals(2, weather.calls)
        assertEquals(2, port.clears)
    }

    @Test
    fun aSettingsChangeRefreshesAtOnceWithoutClearing() = runTest {
        val h = harness()
        h.start()
        h.ready()
        h.config[DashboardFeature.ID] = mapOf(
            "widgets" to SettingValue.TextList(listOf("weather")),
            "clear_on_connect" to SettingValue.Flag(false),
        )
        weather.temperature = 20.0
        testScheduler.runCurrent()
        assertEquals(2, weather.calls)
        assertEquals(1, port.clears)
        assertEquals("Weather", kinds().last())
        assertEquals(1, calendar.calls)
    }

    @Test
    fun theCalendarKeepsTheLastGoodAnswerAndDropsEventsThatEnded() = runTest {
        val h = harness()
        h.start()
        h.ready()
        val pushesAfterConnect = port.pushes.size

        calendar.result = ProviderResult.Failed(ProviderError.Network("down"))
        testScheduler.advanceTimeBy(301.seconds)
        assertEquals(pushesAfterConnect, port.pushes.size)
        assertEquals(listOf(ProviderError.Network("down")), feature.status.value.problems[WidgetKind.Calendar])

        testScheduler.advanceTimeBy(2.hours)
        assertEquals(DashboardWidget.Calendar(emptyList()), port.pushes.last().single())
    }

    @Test
    fun missingProvidersAreReportedAndNothingIsPushedForThem() = runTest {
        val h = harness(ProviderSet.Empty)
        h.config[DashboardFeature.ID] = mapOf("clear_on_connect" to SettingValue.Flag(false))
        h.start()
        h.ready()
        assertEquals(0, port.clears)
        assertEquals(emptyList(), port.pushes)
        assertEquals(WidgetStatus.NoProvider, feature.status.value.widgets[WidgetKind.Calendar])
    }

    @Test
    fun refreshNowRunsARefreshBeforeTheSchedule() = runTest {
        val h = harness()
        h.start()
        h.ready()
        feature.refreshNow()
        testScheduler.advanceTimeBy(1.minutes)
        assertEquals(2, weather.calls)
    }

    @Test
    fun aFailureThatPassedIsNoLongerReportedEvenWhenTheDataIsTheSame() = runTest {
        val h = harness()
        h.start()
        h.ready()
        weather.failing = true
        testScheduler.advanceTimeBy(301.seconds)
        assertIs<WidgetStatus.FetchFailed>(feature.status.value.widgets[WidgetKind.Weather])
        weather.failing = false
        testScheduler.advanceTimeBy(300.seconds)
        assertIs<WidgetStatus.Shown>(feature.status.value.widgets[WidgetKind.Weather])
        assertEquals(4, port.pushes.size, "the glasses already show it")
    }
}
