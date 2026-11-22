package net.prototux.nothingeven.ui.graph.live

import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.DashboardConfig
import net.prototux.nothingeven.core.data.config.EndpointConfig
import net.prototux.nothingeven.core.data.config.EvenAiConfig
import net.prototux.nothingeven.core.data.config.InputConfig
import net.prototux.nothingeven.core.data.config.NewsConfig
import net.prototux.nothingeven.core.data.config.WeatherConfig
import net.prototux.nothingeven.core.data.config.problems
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.features.evenai.EvenAiConfigs
import net.prototux.nothingeven.core.features.evenai.EvenAiFeature
import net.prototux.nothingeven.core.features.input.InputFeature
import net.prototux.nothingeven.core.features.settings.SettingsFeature
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.DarkMode
import net.prototux.nothingeven.ui.model.Endpoint
import net.prototux.nothingeven.ui.model.EndpointKind
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.NotificationSettings
import net.prototux.nothingeven.ui.model.ThemeId
import net.prototux.nothingeven.ui.model.WidgetKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsMappingTest {
    private val edited = AppSettings(
        // Not the default theme (Nothing since P6), so the round trip shows it.
        theme = ThemeId.Even,
        darkMode = DarkMode.Dark,
        dynamicColor = false,
        firstRunDone = true,
        endpoints = mapOf(
            EndpointKind.Llm to Endpoint(EndpointKind.Llm, "http://assistant.local:8080/v1", "qwen3"),
            EndpointKind.Lapin to Endpoint(EndpointKind.Lapin, "wss://assistant.local/v1/device"),
            EndpointKind.News to Endpoint(EndpointKind.News, "https://news.example/rss"),
            EndpointKind.Stocks to Endpoint(EndpointKind.Stocks, "https://q.example/{symbol}"),
        ),
        notifications = NotificationSettings(
            enabled = true,
            apps = listOf(NotificationApp("org.signal", "Signal", true), NotificationApp("mail", "Mail = work", false)),
        ),
    ).withFeature(Feature.Teleprompt) { it.copy(enabled = false) }
        .withFeature(Feature.Dashboard) { it.copy(evenCloud = true) }
        .let { s -> s.copy(dashboard = s.dashboard.move(WidgetKind.Stocks, -1).update(WidgetKind.News) { it.copy(enabled = false) }) }

    @Test
    fun theDefaultsMatchTheScreensDefaultsWhereBothExist() {
        val s = AppConfig().toSettings()
        val screens = AppSettings()
        assertEquals(screens.theme, s.theme)
        assertEquals(screens.darkMode, s.darkMode)
        assertEquals(screens.firstRunDone, s.firstRunDone)
        assertEquals(screens.evenCloud, s.evenCloud)
        assertEquals(screens.features, s.features)
        assertEquals(screens.dashboard.widgets, s.dashboard.widgets, "same widgets, order and providers")
        assertEquals(emptyList(), AppConfig().withSettings(s).problems())
    }

    @Test
    fun whatTheScreensSetSurvivesTheConfig() {
        val config = AppConfig().withSettings(edited)
        assertEquals(emptyList(), config.problems())
        val back = config.toSettings()
        assertEquals(edited.theme, back.theme)
        assertEquals(edited.darkMode, back.darkMode)
        assertEquals(edited.dynamicColor, back.dynamicColor)
        assertEquals(edited.firstRunDone, back.firstRunDone)
        assertEquals(edited.features, back.features)
        assertEquals(edited.dashboard, back.dashboard)
        assertEquals(edited.notifications, back.notifications)
        EndpointKind.entries.forEach { assertEquals(edited.endpoint(it).url, back.endpoint(it).url, "$it") }
        assertEquals("qwen3", back.endpoint(EndpointKind.Llm).model)
        assertEquals(config, config.withSettings(back), "mapping twice changes nothing")
    }

    @Test
    fun theConfigKeepsWhatTheScreensDoNotShow() {
        val rich = AppConfig(
            evenAi = EvenAiConfig(backend = "lapin"),
            input = InputConfig("left", listOf("ring.long_press=even_ai")),
            weather = WeatherConfig(lat = 45.0, lon = 4.0, city = "Lyon"),
            news = NewsConfig(feeds = listOf("https://a.example/rss", "https://b.example/rss")),
            dashboard = DashboardConfig(widgets = listOf("weather", "quicklist", "news"), disabledWidgets = listOf("quicklist")),
            tts = EndpointConfig("https://tts.example/v1", "kokoro"),
        )
        val c = rich.withSettings(rich.toSettings().copy(theme = ThemeId.Even))
        assertEquals("even", c.ui.theme)
        assertEquals(rich.evenAi, c.evenAi)
        assertEquals(rich.input, c.input)
        assertEquals(rich.weather, c.weather)
        assertEquals(rich.news.feeds, c.news.feeds, "the second feed is kept")
        assertEquals(rich.tts, c.tts)
        assertTrue("quicklist" in c.dashboard.widgets && "quicklist" in c.dashboard.disabledWidgets)

        val firstFeedChanged = rich.toSettings().let { s ->
            s.copy(endpoints = s.endpoints + (EndpointKind.News to Endpoint(EndpointKind.News, "https://c.example/rss")))
        }
        assertEquals(listOf("https://c.example/rss", "https://b.example/rss"), rich.withSettings(firstFeedChanged).news.feeds)
    }

    @Test
    fun theScreensJsonStocksAreTheConfigsCustomProvider() {
        assertEquals("custom", AppConfig().withSettings(AppSettings()).stocks.provider)
        assertEquals("json", AppConfig().toSettings().dashboard.widget(WidgetKind.Stocks).provider)
    }

    @Test
    fun anEvenCloudProviderIsDroppedOnceTheDashboardMayNotUseIt() {
        val config = AppConfig().withSettings(edited.withEvenCloud(true)).let { it.copy(weather = it.weather.copy(provider = "even")) }
        assertEquals("even", config.toSettings().dashboard.widget(WidgetKind.Weather).provider)
        val off = config.copy(evenCloud = config.evenCloud.copy(enabled = false))
        assertEquals("open-meteo", off.toSettings().dashboard.widget(WidgetKind.Weather).provider)
        assertEquals(listOf("dashboard"), off.evenCloud.features, "the feature toggle is kept while the master is off")
    }

    @Test
    fun theHeyEvenWakeWordFollowsTheConfig() {
        val off = AppConfig(evenAi = EvenAiConfig(heyEven = false))
        assertEquals(SettingValue.Flag(false), featureValues(off, EvenAiFeature.ID)[EvenAiConfigs.WAKE_WORD])
        assertEquals(SettingValue.Flag(true), featureValues(AppConfig(), EvenAiFeature.ID)[EvenAiConfigs.WAKE_WORD])
    }

    @Test
    fun theShortcutMatrixReachesTheInputFeatureInItsOwnNames() {
        val matrix = listOf(
            ShortcutConfig(InputSource.Ring, ShortcutPattern.LongPress, ShortcutAction.EvenAi, Hand.Left),
            ShortcutConfig(InputSource.RightTouchpad, ShortcutPattern.LongPress, ShortcutAction.QuickList, Hand.Left),
        )
        val c = AppConfig().remember(SettingChange.Shortcuts(matrix))
        assertEquals(emptyList(), c.problems())
        val values = featureValues(c, InputFeature.ID)
        assertEquals(SettingValue.Text("left"), values["dominant_hand"])
        assertEquals(
            SettingValue.Pairs(listOf("ring.long_press" to "even_ai", "right_touchpad.long_press" to "quick_list")),
            values["shortcuts"],
        )
        assertFalse("shortcuts" in featureValues(AppConfig(), InputFeature.ID), "never set: the glasses keep theirs")
    }

    @Test
    fun appliedGlassesSettingsAreReappliedOnConnectOnlyWhenSet() {
        assertEquals(setOf("enabled"), featureValues(AppConfig(), SettingsFeature.ID).keys, "nothing set: nothing sent")
        val c = AppConfig().remember(SettingChange.Brightness(40, auto = false)).remember(SettingChange.HeadUp(true, 25))
            .remember(SettingChange.SilentMode(true))
        val values = featureValues(c, SettingsFeature.ID)
        assertEquals(SettingValue.Integer(40), values["brightness"])
        assertEquals(SettingValue.Flag(false), values["auto_brightness"])
        assertEquals(SettingValue.Integer(25), values["head_up_angle"])
        assertEquals(SettingValue.Flag(true), values["silent_mode"])
        assertFalse("wear_detection" in values)
        val notOnConnect = c.copy(display = c.display.copy(applyOnConnect = false))
        assertEquals(setOf("enabled"), featureValues(notOnConnect, SettingsFeature.ID).keys)
    }

    @Test
    fun aDisabledFeatureIsOffForTheHost() {
        val c = AppConfig().withSettings(AppSettings().withFeature(Feature.Notifications) { it.copy(enabled = false) })
        assertEquals(listOf("notifications"), c.features.disabled)
        assertEquals(SettingValue.Flag(false), featureValues(c, Feature.Notifications.id)["enabled"])
        assertEquals(SettingValue.Flag(true), featureValues(c, Feature.EvenAi.id)["enabled"])
    }
}
