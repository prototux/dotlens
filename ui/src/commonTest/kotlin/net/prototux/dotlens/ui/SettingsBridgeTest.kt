package net.prototux.dotlens.ui

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.data.SecretStore
import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.core.data.config.NetworkConfig
import net.prototux.dotlens.core.data.config.WeatherConfig
import net.prototux.dotlens.core.device.NotificationApp
import net.prototux.dotlens.core.features.dashboard.DashboardFeature
import net.prototux.dotlens.core.features.notifications.NotificationsFeature
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.net.HttpFactory
import net.prototux.dotlens.core.providers.builtinProviders
import net.prototux.dotlens.core.providers.calendar.CalendarProvider
import net.prototux.dotlens.core.providers.news.NewsProvider
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.stocks.StocksProvider
import net.prototux.dotlens.core.providers.weather.WeatherProvider
import net.prototux.dotlens.ui.graph.live.ProviderBuilder
import net.prototux.dotlens.ui.graph.live.SettingsFeatureConfig
import net.prototux.dotlens.ui.graph.live.SettingsProviders
import net.prototux.dotlens.ui.graph.live.id
import net.prototux.dotlens.ui.graph.live.netSettings
import net.prototux.dotlens.ui.graph.live.withProviderValue
import net.prototux.dotlens.ui.graph.live.withSettings
import net.prototux.dotlens.ui.model.AppSettings
import net.prototux.dotlens.ui.model.Endpoint
import net.prototux.dotlens.ui.model.EndpointKind
import net.prototux.dotlens.ui.model.Feature
import net.prototux.dotlens.ui.model.NotificationSettings
import net.prototux.dotlens.ui.model.ProviderRef
import net.prototux.dotlens.ui.model.WidgetKind

class SettingsBridgeTest {
    private val chat = NotificationApp("org.example.chat", "Chat", enabled = true)
    private val mail = NotificationApp("org.example.mail", "Mail", enabled = false)

    private fun config(s: AppSettings) = AppConfig().withSettings(s)

    @Test
    fun notificationsForwardOnlyAllowedAppsWhileBothSwitchesAreOn() = runTest {
        val settings = MutableStateFlow(config(AppSettings(notifications = NotificationSettings(enabled = true, apps = listOf(chat, mail)))))
        val source = SettingsFeatureConfig(settings)
        val values = source.settings(NotificationsFeature.ID).first()
        assertEquals(SettingValue.Flag(true), values["enabled"])
        assertEquals(SettingValue.Pairs(listOf("org.example.chat" to "Chat")), values["apps"])

        settings.value = settings.value.copy(notifications = settings.value.notifications.copy(enabled = false))
        assertEquals(SettingValue.Flag(false), source.settings(NotificationsFeature.ID).first()["enabled"])
    }

    @Test
    fun dashboardWidgetsKeepTheScreensOrderAndRefresh() = runTest {
        val dash = AppSettings().dashboard.let { d ->
            d.move(WidgetKind.News, -1).move(WidgetKind.News, -1).update(WidgetKind.Stocks) { it.copy(enabled = false) }.copy(refreshMinutes = 10)
        }
        val values = SettingsFeatureConfig(MutableStateFlow(config(AppSettings(dashboard = dash)))).settings(DashboardFeature.ID).first()
        assertEquals(SettingValue.TextList(listOf("news", "calendar", "weather")), values["widgets"])
        assertEquals(SettingValue.Real(600.0), values["refresh_s"])
    }

    @Test
    fun theNetPolicyGetsEvenCloudOnlyWithBothSwitchesAndCleartextOnlyForEnteredHosts() {
        val s = AppSettings(
            endpoints = mapOf(
                EndpointKind.Llm to Endpoint(EndpointKind.Llm, "http://Assistant.Local:8080/v1"),
                EndpointKind.Lapin to Endpoint(EndpointKind.Lapin, "ws://[fd00::5]:9000/ws"),
                EndpointKind.News to Endpoint(EndpointKind.News, "https://feeds.example/rss"),
            ),
        ).withFeature(Feature.Dashboard) { it.copy(evenCloud = true) }
        assertEquals(emptySet(), config(s).netSettings().evenCloudFeatures, "the master switch is off")
        val on = config(s.withEvenCloud(true)).copy(network = NetworkConfig(cleartextHosts = listOf("LAN-box"))).netSettings()
        assertEquals(setOf(FeatureId("dashboard")), on.evenCloudFeatures)
        assertEquals(setOf("assistant.local", "fd00::5", "lan-box"), on.cleartextHosts)
        assertEquals(FeatureId("even_ai"), Feature.EvenAi.id)
    }

    @Test
    fun theFeatureIdsOfTheScreensAreTheRunningFeaturesOwn() {
        assertEquals(DashboardFeature.ID, Feature.Dashboard.id)
        assertEquals(NotificationsFeature.ID, Feature.Notifications.id)
    }

    @Test
    fun theDashboardsProvidersFollowTheConfigTheProvidersScreenAndTheStoredKeys() = runTest {
        val config = MutableStateFlow(AppConfig().copy(news = AppConfig().news.copy(feeds = emptyList())))
        val log = mutableListOf<String>()
        val secrets = MemorySecrets()
        val builder = ProviderBuilder(builtinProviders(), secrets, MockFactory(), log::add)
        val providers = SettingsProviders(config, builder, log::add)
        assertTrue(providers.all(NewsProvider).isEmpty(), "no feed URL yet")
        assertTrue(providers.all(NewsProvider).isEmpty())
        assertEquals(1, log.count { "feeds" in it }, "said once, not at every refresh: $log")
        assertTrue(providers.all(WeatherProvider).isEmpty(), "Open-Meteo needs a location")

        config.value = config(AppSettings(endpoints = mapOf(EndpointKind.News to Endpoint(EndpointKind.News, "https://feeds.example/rss"))))
            .copy(weather = WeatherConfig(lat = 45.76, lon = 4.84, city = "Lyon"))
        assertEquals(1, providers.all(NewsProvider).size)
        assertEquals(1, providers.all(WeatherProvider).size, "the config's location builds Open-Meteo")

        // Typed on the Providers screen only, never in [stocks].
        assertTrue(providers.all(StocksProvider).isEmpty())
        config.value = config.value
            .withProviderValue(ProviderRef("stocks", "json"), "custom_url", SettingValue.Text("https://quotes.example/{symbol}"))
            .withProviderValue(ProviderRef("stocks", "json"), "symbols", SettingValue.TextList(listOf("AIR.PA")))
        assertEquals(1, providers.all(StocksProvider).size, "$log")
        builder.close()
    }

    @Test
    fun theDashboardsCalDavCalendarSignsInWithTheAccount() = runTest {
        val log = mutableListOf<String>()
        val picked = AppSettings().let { s -> s.copy(dashboard = s.dashboard.update(WidgetKind.Calendar) { it.copy(provider = "caldav") }) }
        val config = MutableStateFlow(config(picked))
        val builder = ProviderBuilder(builtinProviders(), MemorySecrets(), MockFactory(), log::add)
        val providers = SettingsProviders(config, builder, log::add)
        assertTrue(providers.all(CalendarProvider).isEmpty(), "no account yet")
        config.value = config.value.withProviderValue(ProviderRef("caldav_account", "caldav"), "url", SettingValue.Text("https://dav.example/cal/"))
        assertEquals(1, providers.all(CalendarProvider).size, "$log")
        builder.close()
    }

    private class MockFactory : HttpFactory {
        override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
            HttpClient(MockEngine { respond("") })
    }
}

private class MemorySecrets : SecretStore {
    private val map = mutableMapOf<String, String>()

    override suspend fun get(key: String): String? = map[key]
    override suspend fun put(key: String, value: String) {
        map[key] = value
    }
    override suspend fun delete(key: String) {
        map -= key
    }
}
