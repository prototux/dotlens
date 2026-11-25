package net.prototux.nothingeven.core.data.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ConfigTomlTest {
    private val custom = AppConfig(
        display = DisplayConfig(brightness = 40, headUp = true, headUpAngle = 25, hudHeight = 6),
        weather = WeatherConfig(city = "Lyon", lat = 45.76, lon = 4.84, units = "imperial"),
        news = NewsConfig(feeds = listOf("https://news.example.org/rss", "https://other.example.org/atom"), maxItems = 4),
        stocks = StocksConfig(symbols = listOf("AAPL", "MC.PA"), provider = "custom", customUrl = "https://q.example.org/{symbol}"),
        calendar = CalendarConfig(icsUrls = listOf("https://cloud.example.org/cal.ics"), daysAhead = 5, androidCalendar = false),
        dashboard = DashboardConfig(refreshS = 120, clock24h = false, nativeWidgets = listOf("news", "schedule")),
        notifications = NotificationsConfig(enabled = true, allowedApps = listOf("org.signal", "com.example.mail"), doNotDisturb = true),
        evenCloud = EvenCloudConfig(enabled = true, features = listOf("firmware")),
        network = NetworkConfig(cleartextHosts = listOf("assistant.local", "192.168.1.20"), offline = true),
        ui = UiConfig(theme = "nothing", darkMode = "dark", dynamicColor = false),
        features = FeaturesConfig(disabled = listOf("teleprompt")),
        input = InputConfig(dominantHand = "left", shortcuts = listOf("ring.long_press=even_ai", "left_touchpad.long_press=menu")),
        llm = EndpointConfig("http://assistant.local:8080/v1", "qwen3"),
        stt = EndpointConfig("https://stt.example.org/v1", "whisper-large-v3"),
        evenAi = EvenAiConfig(
            backend = "lapin", lapinFallback = "fail", autoExitS = 60, suggestionSources = listOf("calendar"),
            searchEngineUrl = "https://search.example.org/search?q={q}", speakReplies = true, systemPrompt = "Be \"brief\".",
        ),
        providers = ProvidersConfig(
            selected = listOf("translate=libretranslate"),
            values = listOf(
                "assistant.lapin.only_tools=[\"g2_brightness\"]", "geocoder.nominatim.base_url=\"https://nominatim.example.org\"",
                "llm.openai.temperature=0.2", "stt.openai.language=\"fr\"",
            ),
        ),
        lapin = LapinConfig(url = "ws://assistant.local:8765/v1/device", playReplies = true),
    ).let { c ->
        c.copy(
            dashboard = c.dashboard.copy(widgets = listOf("news", "calendar", "weather"), disabledWidgets = listOf("weather")),
            notifications = c.notifications.copy(appNames = listOf("org.signal=Signal", "x.y=Name = with equals")),
        )
    }

    @Test
    fun defaultsAndCustomValuesRoundTrip() {
        assertEquals(ConfigDecode.Ok(AppConfig()), ConfigToml.decode(ConfigToml.encode(AppConfig())))
        assertEquals(ConfigDecode.Ok(custom), ConfigToml.decode(ConfigToml.encode(custom)))
    }

    @Test
    fun theFileIsHumanReadableAndSecretFree() {
        val text = ConfigToml.encode(AppConfig())
        assertTrue(text.startsWith("# NothingEven configuration."), text)
        assertTrue(Regex("""(?m)^schema_version\s*=\s*3$""").containsMatchIn(text), text)
        assertTrue("[even_cloud]" in text, text)
        assertTrue(Regex("""(?m)^\s*enabled\s*=\s*false$""").containsMatchIn(text), text)
        assertFalse("api_key" in text, text)
        assertFalse(Regex("""(?m)^\s*brightness\s*=""").containsMatchIn(text), "unset values are left out:\n$text")
    }

    @Test
    fun blankTextMeansDefaults() {
        assertEquals(ConfigDecode.Ok(AppConfig()), ConfigToml.decode(" \n"))
    }

    @Test
    fun aFileWithoutSchemaVersionIsTreatedAsV1() {
        assertEquals(ConfigDecode.Failed(ConfigProblem.NoSchemaVersion), ConfigToml.decode("[display]\nbrightness = 40\n"))
    }

    @Test
    fun aNewerSchemaIsRefused() {
        assertEquals(ConfigDecode.Failed(ConfigProblem.TooNew(4)), ConfigToml.decode("schema_version = 4\n"))
        assertIs<ConfigProblem.Invalid>(assertIs<ConfigDecode.Failed>(ConfigToml.decode("schema_version = 0\n")).problem)
    }

    @Test
    fun aSchema1FileKeepsMeaningOpenWeatherMap() {
        val text = """
            schema_version = 1
            [weather]
            base_url = "https://api.openweathermap.org/data/2.5"
            city = "Lyon"
            [display]
            brightness = 40
        """.trimIndent()
        val expected = AppConfig(display = DisplayConfig(brightness = 40), weather = WeatherConfig(city = "Lyon", provider = "openweathermap"))
        assertEquals(ConfigDecode.Ok(expected), ConfigToml.decode(text))

        val ownServer = "schema_version = 1\n[weather]\nbase_url = \"https://owm.example.org/2.5\"\n"
        val weather = assertIs<ConfigDecode.Ok>(ConfigToml.decode(ownServer)).config.weather
        assertEquals(WeatherConfig(baseUrl = "https://owm.example.org/2.5", provider = "openweathermap"), weather)
    }

    @Test
    fun aNewFileIsWrittenAtTheCurrentSchema() {
        val migrated = assertIs<ConfigDecode.Ok>(ConfigToml.decode("schema_version = 1\n")).config
        assertEquals(AppConfig.SCHEMA_VERSION, migrated.schemaVersion)
        assertTrue("schema_version = ${AppConfig.SCHEMA_VERSION}" in ConfigToml.encode(migrated))
    }

    @Test
    fun noSecretEverReachesTheFile() {
        val text = ConfigToml.encode(custom)
        assertFalse(Regex("""(?m)^\s*(api_key|token)\s*=""").containsMatchIn(text), text)
    }

    @Test
    fun unknownKeysAndSectionsAreIgnored() {
        val text = """
            schema_version = 2
            [display]
            brightness = 40
            future_key = 3
            [future_section]
            x = "y"
        """.trimIndent()
        assertEquals(ConfigDecode.Ok(AppConfig(display = DisplayConfig(brightness = 40))), ConfigToml.decode(text))
    }

    @Test
    fun outOfRangeValuesAreReportedByKey() {
        val text = "schema_version = 2\n[display]\nbrightness = 140\nhud_depth = 3\n"
        val failed = assertIs<ConfigDecode.Failed>(ConfigToml.decode(text))
        val problems = assertIs<ConfigProblem.Invalid>(failed.problem).problems
        assertEquals(listOf("display.brightness", "display.hud_depth"), problems.map { it.substringBefore(':') })
    }

    @Test
    fun brokenSyntaxIsASyntaxProblem() {
        val failed = assertIs<ConfigDecode.Failed>(ConfigToml.decode("schema_version = 1\n[display\nbrightness = "))
        assertIs<ConfigProblem.Syntax>(failed.problem)
    }

    @Test
    fun validationCoversEverySection() {
        assertEquals(emptyList(), AppConfig().problems())
        assertEquals(emptyList(), custom.problems())
        val bad = AppConfig(
            schemaVersion = 0,
            ui = UiConfig(theme = "neon", darkMode = "dim"),
            features = FeaturesConfig(disabled = listOf("")),
            input = InputConfig(dominantHand = "both", shortcuts = listOf("ring.long_press=even_ai", "ring long press")),
            llm = EndpointConfig(baseUrl = "assistant.local/v1"),
            evenAi = EvenAiConfig(backend = "cloud", lapinFallback = "local"),
            lapin = LapinConfig(url = "https://assistant.local"),
            weather = WeatherConfig(units = "kelvin", lat = 91.0, provider = "darksky"),
            news = NewsConfig(feeds = listOf("feeds.example.org/rss"), provider = "x"),
            stocks = StocksConfig(provider = "custom", customUrl = "https://q.example.org/quote"),
            calendar = CalendarConfig(provider = "outlook"),
            dashboard = DashboardConfig(
                refreshS = 0, nativeWidgets = listOf("news", "news", "radar"),
                widgets = listOf("news", "news", "radar"), disabledWidgets = listOf("stocks"),
            ),
            notifications = NotificationsConfig(appNames = listOf("=Name", "no-separator")),
            evenCloud = EvenCloudConfig(features = listOf(" ")),
            network = NetworkConfig(cleartextHosts = listOf("http://assistant.local", "host:8080", "::1", "lan-box")),
        )
        val keys = bad.problems().map { it.substringBefore(':') }
        assertEquals(
            listOf(
                "schema_version", "ui.theme", "ui.dark_mode", "features.disabled", "input.dominant_hand", "input.shortcuts",
                "llm.base_url", "even_ai.backend", "even_ai.lapin_fallback", "lapin.url",
                "weather.provider", "weather.units", "weather.lat", "news.feeds", "news.provider", "stocks.custom_url",
                "calendar.provider", "dashboard.refresh_s", "dashboard.native_widgets", "dashboard.native_widgets",
                "dashboard.widgets", "dashboard.widgets", "dashboard.disabled_widgets",
                "notifications.app_names", "notifications.app_names", "even_cloud.features", "network.cleartext_hosts",
            ),
            keys,
        )
        assertTrue(bad.problems().last().contains("[http://assistant.local, host:8080]"), bad.problems().last())
    }
}
