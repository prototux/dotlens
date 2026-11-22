package net.prototux.nothingeven.ui

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.features.dashboard.DashboardFeature
import net.prototux.nothingeven.core.features.notifications.NotificationsFeature
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.core.providers.news.NewsProvider
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.weather.WeatherProvider
import net.prototux.nothingeven.ui.graph.live.SettingsFeatureConfig
import net.prototux.nothingeven.ui.graph.live.SettingsProviders
import net.prototux.nothingeven.ui.graph.live.SharedClients
import net.prototux.nothingeven.ui.graph.live.id
import net.prototux.nothingeven.ui.graph.live.netSettings
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Endpoint
import net.prototux.nothingeven.ui.model.EndpointKind
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.NotificationSettings
import net.prototux.nothingeven.ui.model.WidgetKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SettingsBridgeTest {
    private val chat = NotificationApp("org.example.chat", "Chat", enabled = true)
    private val mail = NotificationApp("org.example.mail", "Mail", enabled = false)

    @Test
    fun notificationsForwardOnlyAllowedAppsWhileBothSwitchesAreOn() = runTest {
        val settings = MutableStateFlow(AppSettings(notifications = NotificationSettings(enabled = true, apps = listOf(chat, mail))))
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
        val values = SettingsFeatureConfig(MutableStateFlow(AppSettings(dashboard = dash))).settings(DashboardFeature.ID).first()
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
        assertEquals(emptySet(), s.netSettings().evenCloudFeatures, "the master switch is off")
        val on = s.withEvenCloud(true).netSettings()
        assertEquals(setOf(FeatureId("dashboard")), on.evenCloudFeatures)
        assertEquals(setOf("assistant.local", "fd00::5"), on.cleartextHosts)
        assertEquals(FeatureId("even_ai"), Feature.EvenAi.id)
    }

    @Test
    fun providersAreBuiltFromTheEndpointsAndRebuiltOnlyWhenTheyChange() {
        val http = SharedClients(MockFactory())
        val settings = MutableStateFlow(AppSettings())
        val log = mutableListOf<String>()
        val providers = SettingsProviders(settings, builtinProviders(), http, log::add)
        assertTrue(providers.all(NewsProvider).isEmpty(), "no feed URL yet")
        assertTrue(log.any { "feeds" in it }, "$log")

        settings.value = AppSettings(endpoints = mapOf(EndpointKind.News to Endpoint(EndpointKind.News, "https://feeds.example/rss")))
        val news = providers.all(NewsProvider).single()
        assertSame(news, providers.all(NewsProvider).single(), "unchanged settings reuse the providers")
        assertTrue(providers.all(WeatherProvider).isEmpty(), "Open-Meteo needs a location the screens do not offer yet")
        http.close()
    }

    private class MockFactory : HttpFactory {
        override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
            HttpClient(MockEngine { respond("") })
    }
}
