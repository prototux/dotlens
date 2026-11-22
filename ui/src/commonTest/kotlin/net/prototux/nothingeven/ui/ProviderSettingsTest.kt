package net.prototux.nothingeven.ui

import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.DashboardOwned
import net.prototux.nothingeven.ui.model.Endpoint
import net.prototux.nothingeven.ui.model.EndpointKind
import net.prototux.nothingeven.ui.model.Parsed
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.WeatherLocation
import net.prototux.nothingeven.ui.model.cleartextWarning
import net.prototux.nothingeven.ui.model.providerValues
import net.prototux.nothingeven.ui.model.userUrls
import net.prototux.nothingeven.ui.providers.FieldText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProviderSettingsTest {
    private fun field(type: SettingType) = SettingField("k", type, "Field")

    @Test
    fun everyTypeSurvivesTheTextField() {
        val values = mapOf(
            SettingType.Text to SettingValue.Text("hello"),
            SettingType.Url to SettingValue.Text("https://x.example/v1"),
            SettingType.Integer to SettingValue.Integer(42),
            SettingType.Real to SettingValue.Real(0.25),
            SettingType.Flag to SettingValue.Flag(true),
            SettingType.TextList to SettingValue.TextList(listOf("https://a.example/rss", "https://b.example/rss")),
            SettingType.Pairs to SettingValue.Pairs(listOf("org.example" to "Example", "com.chat" to "Chat")),
        )
        for ((type, v) in values) {
            assertEquals(Parsed.Ok(v), FieldText.parse(field(type), FieldText.show(v)), "$type")
        }
    }

    @Test
    fun blankIsUnsetAndBadNumbersAreNamed() {
        assertEquals(Parsed.Ok(null), FieldText.parse(field(SettingType.Integer), "  "))
        assertEquals(Parsed.Bad("Field must be a whole number"), FieldText.parse(field(SettingType.Integer), "4.5"))
        assertIs<Parsed.Bad>(FieldText.parse(field(SettingType.Real), "NaN"))
        assertIs<Parsed.Bad>(FieldText.parse(field(SettingType.Flag), "yes"))
        assertIs<Parsed.Bad>(FieldText.parse(field(SettingType.Pairs), "no equals sign"))
        assertEquals(Parsed.Ok(SettingValue.TextList(listOf("a", "b", "c"))), FieldText.parse(field(SettingType.TextList), "a, b\n\nc"))
    }

    @Test
    fun cleartextIsWarnedForHttpAndWsOnly() {
        assertNotNull(cleartextWarning("http://llm.lan:8080/v1"))
        assertNotNull(cleartextWarning("ws://assistant.local/ws"))
        assertNull(cleartextWarning("https://llm.example"))
        assertNull(cleartextWarning("wss://lapin.example/ws"))
        assertNull(cleartextWarning("not a url"))
    }

    @Test
    fun everyUrlTheUserEnteredFeedsTheCleartextList() {
        val llm = ProviderRef("llm", "openai")
        val s = AppSettings(
            endpoints = mapOf(EndpointKind.News to Endpoint(EndpointKind.News, "http://rss.lan/feed")),
        ).let {
            it.copy(
                providers = it.providers.withValues(llm, mapOf("base_url" to SettingValue.Text("http://llm.lan/v1"), "model" to SettingValue.Text("qwen"))),
                evenAi = it.evenAi.copy(searchEngineUrl = "http://searx.lan"),
            )
        }
        assertEquals(setOf("http://rss.lan/feed", "http://llm.lan/v1", "http://searx.lan"), s.userUrls().toSet())
    }

    @Test
    fun theDashboardSuppliesLocationAndSymbolsToTheirProviders() {
        val base = AppSettings()
        val s = base.copy(dashboard = base.dashboard.copy(weather = WeatherLocation(1.5, 2.5, "Here"), stockSymbols = listOf("AAPL")))
        val weather = s.providerValues(ProviderRef("weather", "open_meteo"))
        assertEquals(SettingValue.Real(1.5), weather["latitude"])
        assertEquals(SettingValue.Real(2.5), weather["lon"])
        assertEquals(SettingValue.Text("Here"), weather["location_name"])
        assertNull(weather["city"], "coordinates win over a city lookup")
        assertEquals(SettingValue.TextList(listOf("AAPL")), s.providerValues(ProviderRef("stocks", "json"))["symbols"])
        assertTrue(DashboardOwned.ownedValues("llm", s.dashboard).isEmpty())
    }
}
