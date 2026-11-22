package net.prototux.nothingeven.core.providers

import net.prototux.nothingeven.core.providers.calendar.IcsCalendarFactory
import net.prototux.nothingeven.core.providers.calendar.PhoneCalendarFactory
import net.prototux.nothingeven.core.providers.calendar.PhoneCalendarSource
import net.prototux.nothingeven.core.providers.news.RssFactory
import net.prototux.nothingeven.core.providers.stocks.JsonQuotesFactory
import net.prototux.nothingeven.core.providers.weather.OpenMeteoFactory
import net.prototux.nothingeven.core.providers.weather.OpenWeatherFactory

/** Every provider compiled into the app. [phoneCalendar] is null where the platform has none (desktop). */
fun builtinProviders(phoneCalendar: PhoneCalendarSource? = null): ProviderRegistry = ProviderRegistry(
    listOfNotNull<ProviderFactory<*, *>>(
        OpenMeteoFactory,
        OpenWeatherFactory,
        RssFactory,
        JsonQuotesFactory,
        IcsCalendarFactory(),
        phoneCalendar?.let(::PhoneCalendarFactory),
    ),
)
