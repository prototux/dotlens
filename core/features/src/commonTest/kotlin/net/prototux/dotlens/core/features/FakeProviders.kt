package net.prototux.dotlens.core.features

import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.calendar.CalendarEvent
import net.prototux.dotlens.core.providers.calendar.CalendarProvider
import net.prototux.dotlens.core.providers.news.NewsItem
import net.prototux.dotlens.core.providers.news.NewsProvider
import net.prototux.dotlens.core.providers.stocks.Quote
import net.prototux.dotlens.core.providers.stocks.StocksProvider
import net.prototux.dotlens.core.providers.weather.WeatherCondition
import net.prototux.dotlens.core.providers.weather.WeatherProvider
import net.prototux.dotlens.core.providers.weather.WeatherReport
import kotlin.time.Instant

class FakeWeather(var temperature: Double = 12.34) : WeatherProvider {
    var calls = 0
    var failing = false

    override suspend fun current(): ProviderResult<WeatherReport> {
        calls++
        if (failing) return ProviderResult.Failed(ProviderError.Network("down"))
        return ProviderResult.Ok(WeatherReport(temperature, WeatherCondition.Rain, night = false, "rain", "Paris"))
    }
}

class FakeCalendar(var result: ProviderResult<List<CalendarEvent>>) : CalendarProvider {
    var calls = 0

    override suspend fun events(from: Instant, until: Instant): ProviderResult<List<CalendarEvent>> {
        calls++
        return result
    }
}

class FakeNews : NewsProvider {
    override suspend fun headlines(): ProviderResult<List<NewsItem>> =
        ProviderResult.Ok(listOf(NewsItem("Headline", "Feed", "", "https://x", null)))
}

class FakeStocks : StocksProvider {
    override suspend fun quotes(): ProviderResult<List<Quote>> = ProviderResult.Ok(listOf(Quote("ACME", 10.0, null)))
}
