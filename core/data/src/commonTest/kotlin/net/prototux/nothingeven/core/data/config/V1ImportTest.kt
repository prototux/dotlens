package net.prototux.nothingeven.core.data.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretKeys
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.link.BdAddr

class V1ImportTest {
    /** Shaped like v1 `eveng2 config init` output (python/eveng2/config.py `dump`), trimmed, plus legacy aliases. */
    private val v1 = """
        [glasses]
        left_address = "02:00:00:a1:fa:4c"
        right_address = "02:00:00:A1:FA:4D"
        name_filter = "G2"
        prelude_hex = []
        ack_timeout = 1.5

        [display]
        brightness = 55
        auto_brightness = false
        headup = true
        head_up_angle = -1
        hud_height = 4
        hud_depth = -1
        apply_on_connect = true

        [ring]
        address = "not-a-mac"

        [llm]
        base_url = "http://localhost:8000/v1"
        api_key = "sk-llm"
        headers = {"X-Test" = "1"}

        [weather]
        base_url = "https://api.openweathermap.org/data/2.5"
        api_key = "owm-secret"
        city = "Lyon"
        lat = 45.76
        units = "metric"
        lang = "fr"

        [news]
        feeds = ["https://feeds.bbci.co.uk/news/world/rss.xml", "https://news.example.org/rss"]
        max_items = 8

        [stocks]
        symbols = ["AAPL"]
        provider = "stooq"

        [calendar]
        ics_urls = ["https://cloud.example.org/cal.ics"]
        days_ahead = 3
        android_calendar = true

        [dashboard]
        refresh_s = 120.0
        clock_24h = true
        native = true
        native_widgets = ["schedule", "news"]
        clear_on_connect = false
        celsius = false
        calendar_refresh_s = 900.0
        pages = ["overview"]

        [navigation]
        favorites = [["Home", "10 Main St"]]

        [notifications]
        enabled = true
        method = "native"
        dnd = true
        display_seconds = 7
        apps = [["org.signal", "Signal"], ["com.example.mail", "Mail"]]

        [firmware]
        api_base = "https://api2.evenreal.co"
        token = "even-token"

        [even_ai]
        backend = "lapin"
        lapin_fallback = "local"

        [lapin]
        url = "ws://assistant.local:8765/v1/device"
        owner = "jo"
    """.trimIndent()

    private fun parsed(text: String = v1): V1Import = assertIs<V1Import.Parse.Ok>(V1Import.parse(text)).imported

    @Test
    fun importedSectionsKeepTheirValues() {
        val c = parsed().config
        assertEquals(DisplayConfig(brightness = 55, headUp = true, hudHeight = 4), c.display)
        assertEquals(WeatherConfig(city = "Lyon", lat = 45.76, lang = "fr", provider = "openweathermap"), c.weather)
        assertEquals(NewsConfig(listOf("https://feeds.bbci.co.uk/news/world/rss.xml", "https://news.example.org/rss"), 8), c.news)
        assertEquals(StocksConfig(symbols = listOf("AAPL"), provider = "stooq"), c.stocks)
        assertEquals(CalendarConfig(listOf("https://cloud.example.org/cal.ics"), 3, true), c.calendar)
        assertEquals(
            DashboardConfig(refreshS = 120, calendarRefreshS = 900, celsius = false, nativeWidgets = listOf("schedule", "news"), clearOnConnect = false),
            c.dashboard,
        )
        assertEquals(
            NotificationsConfig(
                enabled = true, displaySeconds = 7, doNotDisturb = true, allowedApps = listOf("org.signal", "com.example.mail"),
                appNames = listOf("org.signal=Signal", "com.example.mail=Mail"),
            ),
            c.notifications,
        )
        assertEquals(EvenCloudConfig(), c.evenCloud)
        assertEquals(EndpointConfig("http://localhost:8000/v1", ""), c.llm)
        assertEquals(EndpointConfig(), c.stt, "a section v1's file does not have stays empty")
        assertEquals(LapinConfig(url = "ws://assistant.local:8765/v1/device"), c.lapin)
        assertEquals(EvenAiConfig(backend = "lapin", lapinFallback = "pipeline"), c.evenAi)
        assertEquals(emptyList(), c.problems())
    }

    @Test
    fun secretsLeaveTheConfigAndAddressesBecomeAPairing() {
        val i = parsed()
        assertEquals(mapOf(SecretKeys.WEATHER_API_KEY to "owm-secret", SecretKeys.LLM_API_KEY to "sk-llm"), i.secrets)
        assertEquals(mapOf(Lens.Left to BdAddr.of("02:00:00:A1:FA:4C"), Lens.Right to BdAddr.of("02:00:00:A1:FA:4D")), i.lenses)
        assertNull(i.ring)
        assertTrue(i.notes.any { "ring.address" in it }, "${i.notes}")
        assertTrue(i.notes.any { "[navigation]" in it && "[firmware]" in it }, "${i.notes}")
        assertTrue(i.notes.none { "[weather]" in it || "[display]" in it || "[llm]" in it || "[lapin]" in it }, "${i.notes}")
        assertTrue(i.notes.any { "lapin" in it && "identity" in it }, "${i.notes}")
    }

    @Test
    fun theLegacyG2SectionAndEmptyFilesImport() {
        assertEquals(DisplayConfig(brightness = 30), parsed("[g2]\nbrightness = 30\n").config.display)
        assertEquals(AppConfig(), parsed("").config)
    }

    @Test
    fun brokenTomlIsASyntaxProblem() {
        assertIs<V1Import.Parse.Failed>(V1Import.parse("[display\nbrightness = "))
    }

    @Test
    fun applyingSavesConfigThenSecretsThenPairing() = runTest {
        val configs = MemoryConfigStore(AppConfig(network = NetworkConfig(cleartextHosts = listOf("assistant.local"))))
        val secrets = MemorySecretStore()
        val pairings = MemoryPairingStore()
        val at = Instant.parse("2026-11-22T10:00:00Z")
        val result = parsed().applyTo(configs, secrets, pairings, at)
        assertIs<ConfigUpdate.Saved>(result)
        assertEquals(listOf("assistant.local"), configs.config.value.network.cleartextHosts, "current [network] kept")
        assertEquals(55, configs.config.value.display.brightness)
        assertEquals("owm-secret", secrets.get(SecretKeys.WEATHER_API_KEY))
        assertEquals(GlassesModel.G2, pairings.stored?.model)
        assertEquals(at, pairings.stored?.pairedAt)
    }

    @Test
    fun applyingKeepsTheProvidersScreenAndNothingEvenOnlyEvenAiKeys() = runTest {
        val ours = EvenAiConfig(
            backend = "pipeline", saveHistory = false, autoExitS = 60, suggestionSources = listOf("notes"),
            searchEngineUrl = "https://search.lan/?q={q}", speakReplies = true, systemPrompt = "Be brief.",
        )
        val providers = ProvidersConfig(selected = listOf("translate=libretranslate"), values = listOf("llm.openai.max_tokens=800"))
        val configs = MemoryConfigStore(AppConfig(evenAi = ours, providers = providers))
        assertIs<ConfigUpdate.Saved>(parsed().applyTo(configs, MemorySecretStore(), MemoryPairingStore(), Instant.DISTANT_PAST))
        assertEquals(providers, configs.config.value.providers)
        assertEquals(ours.copy(backend = "lapin", saveHistory = true), configs.config.value.evenAi, "only v1's three keys are imported")
    }

    @Test
    fun applyingKeepsTheP5Sections() = runTest {
        val current = AppConfig(
            terminal = TerminalConfig(url = "http://term.lan:3456"),
            quicklist = QuickListConfig(backend = "caldav", caldavUrl = "https://dav.lan/tasks/"),
            notes = NotesConfig(backend = "caldav_journal", caldavUrl = "https://dav.lan/notes/"),
            teleprompter = TeleprompterConfig(wpm = 150),
        )
        val configs = MemoryConfigStore(current)
        assertIs<ConfigUpdate.Saved>(parsed().applyTo(configs, MemorySecretStore(), MemoryPairingStore(), Instant.DISTANT_PAST))
        val after = configs.config.value
        assertEquals(current.terminal, after.terminal)
        assertEquals(current.quicklist, after.quicklist)
        assertEquals(current.notes, after.notes)
        assertEquals(current.teleprompter, after.teleprompter)
    }

    @Test
    fun anInvalidImportWritesNothing() = runTest {
        val configs = MemoryConfigStore(AppConfig())
        val secrets = MemorySecretStore()
        val pairings = MemoryPairingStore()
        val result = parsed(v1.replace("brightness = 55", "brightness = 255")).applyTo(configs, secrets, pairings, Instant.DISTANT_PAST)
        assertIs<ConfigUpdate.Invalid>(result)
        assertEquals(AppConfig(), configs.config.value)
        assertEquals(emptyMap(), secrets.values)
        assertNull(pairings.stored)
    }
}

private class MemoryConfigStore(initial: AppConfig) : ConfigStore {
    private val state = MutableStateFlow(initial)
    override val config: StateFlow<AppConfig> = state
    override val loadProblem: ConfigProblem? = null

    override suspend fun update(transform: (AppConfig) -> AppConfig): ConfigUpdate {
        val next = transform(config.value)
        val problems = next.problems()
        if (problems.isNotEmpty()) return ConfigUpdate.Invalid(problems)
        state.value = next
        return ConfigUpdate.Saved(next)
    }
}

private class MemorySecretStore : SecretStore {
    val values = mutableMapOf<String, String>()
    override suspend fun get(key: String) = values[key]
    override suspend fun put(key: String, value: String) { values[key] = value }
    override suspend fun delete(key: String) { values -= key }
}

private class MemoryPairingStore : PairingStore {
    var stored: Pairing? = null
    override suspend fun load() = stored
    override suspend fun save(pairing: Pairing) { stored = pairing }
    override suspend fun clear() { stored = null }
}
