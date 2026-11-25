package net.prototux.dotlens.core.providers

import net.prototux.dotlens.core.data.SecretStore
import net.prototux.dotlens.core.providers.assistant.lapin.LapinFactory
import net.prototux.dotlens.core.providers.caldav.CalDavAccountFactory
import net.prototux.dotlens.core.providers.calendar.CalDavCalendarFactory
import net.prototux.dotlens.core.providers.calendar.IcsCalendarFactory
import net.prototux.dotlens.core.providers.calendar.PhoneCalendarFactory
import net.prototux.dotlens.core.providers.calendar.PhoneCalendarSource
import net.prototux.dotlens.core.providers.decision.JevFactory
import net.prototux.dotlens.core.providers.decision.LayaFactory
import net.prototux.dotlens.core.providers.firmware.EvenFirmwareAccountFactory
import net.prototux.dotlens.core.providers.llm.OpenAiChatFactory
import net.prototux.dotlens.core.providers.nav.MapTilesFactory
import net.prototux.dotlens.core.providers.nav.NominatimFactory
import net.prototux.dotlens.core.providers.nav.OsrmFactory
import net.prototux.dotlens.core.providers.nav.ValhallaFactory
import net.prototux.dotlens.core.providers.news.RssFactory
import net.prototux.dotlens.core.providers.search.OpenSerpFactory
import net.prototux.dotlens.core.providers.search.SearxngFactory
import net.prototux.dotlens.core.providers.stocks.JsonQuotesFactory
import net.prototux.dotlens.core.providers.stocks.StocksProxyFactory
import net.prototux.dotlens.core.providers.stt.OpenAiSttFactory
import net.prototux.dotlens.core.providers.terminal.EvenTerminalFactory
import net.prototux.dotlens.core.providers.translate.LibreTranslateFactory
import net.prototux.dotlens.core.providers.translate.LlmTranslateFactory
import net.prototux.dotlens.core.providers.tts.OpenAiTtsFactory
import net.prototux.dotlens.core.providers.weather.OpenMeteoFactory
import net.prototux.dotlens.core.providers.weather.OpenWeatherFactory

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
