package net.prototux.nothingeven.core.providers

import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.providers.assistant.AssistantBackend
import net.prototux.nothingeven.core.providers.calendar.CalendarProvider
import net.prototux.nothingeven.core.providers.llm.LlmProvider
import net.prototux.nothingeven.core.providers.search.SearchProvider
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.translate.TranslateProvider
import net.prototux.nothingeven.core.providers.tts.TtsProvider
import net.prototux.nothingeven.core.providers.calendar.PhoneCalendarSource
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import net.prototux.nothingeven.core.providers.weather.OpenMeteoFactory
import net.prototux.nothingeven.core.providers.weather.WeatherProvider
import net.prototux.nothingeven.core.providers.weather.WeatherReport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ProviderRegistryTest {
    private object EvenCloudWeather : ProviderFactory<Unit, WeatherProvider> {
        override val kind = WeatherProvider
        override val id = "even"
        override val evenCloud = true
        override val schema = SettingsSchema.Empty
        override fun config(values: SettingValues) = Unit
        override fun create(cfg: Unit, http: HttpFactory): WeatherProvider = error("never built in this test")
    }

    @Test
    fun evenCloudFactoriesAreHiddenWhileTheSwitchIsOff() {
        val registry = ProviderRegistry(listOf(OpenMeteoFactory, EvenCloudWeather))
        assertEquals(listOf("open_meteo"), registry.available(WeatherProvider, evenCloudEnabled = false).map { it.id })
        assertNull(registry.find(WeatherProvider, "even", evenCloudEnabled = false))
        assertSame(EvenCloudWeather, registry.find(WeatherProvider, "even", evenCloudEnabled = true))
    }

    @Test
    fun builtinsTalkToNoEvenServerAndHaveUniqueIds() {
        val registry = builtinProviders(phoneCalendar = PhoneCalendarSource { _, _ -> emptyList() })
        assertTrue(registry.factories.none { it.evenCloud })
        assertEquals(listOf("ics", "caldav", "phone"), registry.available(CalendarProvider, false).map { it.id })
        assertTrue(builtinProviders().available(CalendarProvider, false).none { it.id == "phone" })
    }

    @Test
    fun theAssistantProvidersAreRegisteredAndLapinNeedsASecretStore() {
        val registry = builtinProviders()
        assertEquals(listOf("openai"), registry.available(SttProvider, false).map { it.id })
        assertEquals(listOf("openai"), registry.available(LlmProvider, false).map { it.id })
        assertEquals(listOf("openai"), registry.available(TtsProvider, false).map { it.id })
        assertEquals(listOf("llm", "libretranslate"), registry.available(TranslateProvider, false).map { it.id })
        assertEquals(listOf("searxng", "openserp"), registry.available(SearchProvider, false).map { it.id })
        assertEquals(emptyList(), registry.available(AssistantBackend, false).map { it.id })
        val secrets = object : SecretStore {
            override suspend fun get(key: String): String? = null
            override suspend fun put(key: String, value: String) = Unit
            override suspend fun delete(key: String) = Unit
        }
        assertEquals(listOf("lapin"), builtinProviders(secrets = secrets).available(AssistantBackend, false).map { it.id })
    }

    @Test
    fun duplicateIdsOfOneKindAreRejected() {
        assertFailsWith<IllegalArgumentException> { ProviderRegistry(listOf(OpenMeteoFactory, OpenMeteoFactory)) }
    }

    @Test
    fun buildReportsSchemaErrorsAndNamesTheCaller() {
        val http = MockHttp { respondJson("{}") }
        val invalid = OpenMeteoFactory.build(emptyMap(), http)
        assertEquals(setOf("latitude", "longitude"), assertIs<BuildResult.Invalid>(invalid).errors.map { it.key }.toSet())

        val raw = mapOf("latitude" to SettingValue.Real(1.0), "longitude" to SettingValue.Real(2.0))
        assertIs<BuildResult.Built<*>>(OpenMeteoFactory.build(raw, http))
        assertEquals(listOf("provider:weather/open_meteo"), http.callers)
    }

    @Test
    fun providerSetLooksUpByKind() {
        val weather = object : WeatherProvider {
            override suspend fun current(): ProviderResult<WeatherReport> = error("unused")
        }
        val set = ProviderSet.Builder().add(WeatherProvider, weather).build()
        assertSame(weather, set.first(WeatherProvider))
        assertEquals(emptyList(), set.all(CalendarProvider))
    }

    @Test
    fun mergeSourcesKeepsWhatArrived() {
        val dead = ProviderError.Network("x")
        val merged = mergeSources(listOf(ProviderResult.Ok(listOf(1)), ProviderResult.Failed(dead)))
        assertEquals(ProviderResult.Ok(listOf(1), listOf(dead)), merged)
        assertEquals(ProviderResult.Failed(dead), mergeSources<Int>(listOf(ProviderResult.Failed(dead))))
        assertEquals(ProviderResult.Ok(emptyList<Int>()), mergeSources<Int>(emptyList()))
    }
}
