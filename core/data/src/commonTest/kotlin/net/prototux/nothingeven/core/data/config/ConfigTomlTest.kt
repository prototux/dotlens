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
    )

    @Test
    fun defaultsAndCustomValuesRoundTrip() {
        assertEquals(ConfigDecode.Ok(AppConfig()), ConfigToml.decode(ConfigToml.encode(AppConfig())))
        assertEquals(ConfigDecode.Ok(custom), ConfigToml.decode(ConfigToml.encode(custom)))
    }

    @Test
    fun theFileIsHumanReadableAndSecretFree() {
        val text = ConfigToml.encode(AppConfig())
        assertTrue(text.startsWith("# NothingEven configuration."), text)
        assertTrue(Regex("""(?m)^schema_version\s*=\s*1$""").containsMatchIn(text), text)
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
        assertEquals(ConfigDecode.Failed(ConfigProblem.TooNew(2)), ConfigToml.decode("schema_version = 2\n"))
    }

    @Test
    fun unknownKeysAndSectionsAreIgnored() {
        val text = """
            schema_version = 1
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
        val text = "schema_version = 1\n[display]\nbrightness = 140\nhud_depth = 3\n"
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
            weather = WeatherConfig(units = "kelvin", lat = 91.0),
            news = NewsConfig(feeds = listOf("feeds.example.org/rss")),
            stocks = StocksConfig(provider = "custom"),
            dashboard = DashboardConfig(refreshS = 0, nativeWidgets = listOf("news", "news", "radar")),
            evenCloud = EvenCloudConfig(features = listOf(" ")),
            network = NetworkConfig(cleartextHosts = listOf("http://assistant.local", "host:8080", "::1", "lan-box")),
        )
        val keys = bad.problems().map { it.substringBefore(':') }
        assertEquals(
            listOf(
                "schema_version", "weather.units", "weather.lat", "news.feeds", "stocks.custom_url",
                "dashboard.refresh_s", "dashboard.native_widgets", "dashboard.native_widgets",
                "even_cloud.features", "network.cleartext_hosts",
            ),
            keys,
        )
        assertTrue(bad.problems().last().contains("[http://assistant.local, host:8080]"), bad.problems().last())
    }
}
