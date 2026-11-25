package net.prototux.nothingeven.core.providers

import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.providers.assistant.lapin.LapinFactory
import net.prototux.nothingeven.core.providers.caldav.CalDavAccountFactory
import net.prototux.nothingeven.core.providers.calendar.CalDavCalendarFactory
import net.prototux.nothingeven.core.providers.calendar.IcsCalendarFactory
import net.prototux.nothingeven.core.providers.calendar.PhoneCalendarFactory
import net.prototux.nothingeven.core.providers.calendar.PhoneCalendarSource
import net.prototux.nothingeven.core.providers.decision.JevFactory
import net.prototux.nothingeven.core.providers.decision.LayaFactory
import net.prototux.nothingeven.core.providers.firmware.EvenFirmwareAccountFactory
import net.prototux.nothingeven.core.providers.llm.OpenAiChatFactory
import net.prototux.nothingeven.core.providers.nav.MapTilesFactory
import net.prototux.nothingeven.core.providers.nav.NominatimFactory
import net.prototux.nothingeven.core.providers.nav.OsrmFactory
import net.prototux.nothingeven.core.providers.nav.ValhallaFactory
import net.prototux.nothingeven.core.providers.news.RssFactory
import net.prototux.nothingeven.core.providers.search.OpenSerpFactory
import net.prototux.nothingeven.core.providers.search.SearxngFactory
import net.prototux.nothingeven.core.providers.stocks.JsonQuotesFactory
import net.prototux.nothingeven.core.providers.stocks.StocksProxyFactory
import net.prototux.nothingeven.core.providers.stt.OpenAiSttFactory
import net.prototux.nothingeven.core.providers.terminal.EvenTerminalFactory
import net.prototux.nothingeven.core.providers.translate.LibreTranslateFactory
import net.prototux.nothingeven.core.providers.translate.LlmTranslateFactory
import net.prototux.nothingeven.core.providers.tts.OpenAiTtsFactory
import net.prototux.nothingeven.core.providers.weather.OpenMeteoFactory
import net.prototux.nothingeven.core.providers.weather.OpenWeatherFactory

/**
 * Every provider compiled into the app. [phoneCalendar] is null where the platform has none (desktop); lapin is
 * offered only with a [secrets] store, which holds its device identity. The map tiles listed here have no decoder:
 * they are for the Providers screen (form and test); Navigate builds its own with the platform's (`NavProviders`).
 */
fun builtinProviders(phoneCalendar: PhoneCalendarSource? = null, secrets: SecretStore? = null): ProviderRegistry =
    ProviderRegistry(
        listOfNotNull<ProviderFactory<*, *>>(
            OpenMeteoFactory,
            OpenWeatherFactory,
            RssFactory,
            JsonQuotesFactory,
            StocksProxyFactory,
            IcsCalendarFactory(),
            CalDavAccountFactory,
            CalDavCalendarFactory(),
            phoneCalendar?.let(::PhoneCalendarFactory),
            OpenAiSttFactory,
            OpenAiChatFactory,
            OpenAiTtsFactory,
            LlmTranslateFactory,
            LibreTranslateFactory,
            SearxngFactory,
            LayaFactory,
            JevFactory,
            OpenSerpFactory,
            EvenTerminalFactory,
            EvenFirmwareAccountFactory,
            NominatimFactory,
            OsrmFactory,
            ValhallaFactory,
            MapTilesFactory(),
            secrets?.let(::LapinFactory),
        ),
    )
