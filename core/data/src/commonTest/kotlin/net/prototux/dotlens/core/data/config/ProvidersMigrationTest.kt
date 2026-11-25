package net.prototux.nothingeven.core.data.config

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Schema 2 (P6) -> 3: accounts and Navigate's servers move to `[providers]` without losing a value or a secret (D44). */
class ProvidersMigrationTest {
    /** A P6 config.toml: the P6 key names, written by the same encoder P6 used. */
    private val p6 = AppConfig(
        schemaVersion = 2,
        calendar = CalendarConfig(provider = "caldav"),
        providers = ProvidersConfig(
            selected = listOf("translate=libretranslate"),
            values = listOf(
                "calendar.caldav.timeout=20.0",
                "calendar.caldav.url=\"https://Cloud.Example/remote.php/dav/calendars/me/\"",
                "calendar.caldav.username=\"me\"",
                "llm.openai.temperature=0.2",
            ),
        ),
        notes = NotesConfig(backend = "caldav_journal", caldavUrl = "https://cloud.example/remote.php/dav/calendars/me/journal/", legacyCaldavUsername = "me"),
        quicklist = QuickListConfig(backend = "caldav", caldavUrl = "https://radicale.lan:5232/bob/tasks/", legacyCaldavUsername = "bob"),
        terminal = TerminalConfig(url = "http://192.168.1.20:3456", defaultProvider = "codex", name = "Work Mac"),
        navigation = NavigationConfig(
            favorites = listOf("Home=10 Main St"),
            legacyGeocoderUrl = "https://nominatim.lan", legacyRouter = "valhalla", legacyRouterUrl = "http://valhalla.lan:8002",
            legacyUserAgent = "NothingEven/0.1 (me@example.org)", legacyTileUrl = "https://tiles.lan/{z}/{x}/{y}.png",
            legacyTileAttribution = "© me", legacyOsmFallback = false, legacyOsmTilesPerMinute = 10,
        ),
    )

    private fun migrated(text: String = ConfigToml.encode(p6)): AppConfig = assertIs<ConfigDecode.Ok>(ConfigToml.decode(text)).config

    @Test
    fun theFixtureIsWrittenWithTheP6KeyNames() {
        val text = ConfigToml.encode(p6)
        val lines = listOf(
            "schema_version\\s*=\\s*2", "caldav_username\\s*=\\s*\"me\"", "geocoder_url\\s*=", "router\\s*=\\s*\"valhalla\"", "router_url\\s*=",
            "tile_url\\s*=", "osm_fallback\\s*=\\s*false",
        )
        for (line in lines) assertTrue(Regex("(?m)^\\s*$line").containsMatchIn(text), "$line in\n$text")
    }

    @Test
    fun caldavSourcesOnOneServerShareAnAccountAndEachAppKeepsItsCollection() {
        val c = migrated()
        val values = c.providers.values
        // Calendar and Notes: same server (host case ignored) and user -> one account; QuickList: another.
        assertTrue("caldav_account.caldav.url=\"https://Cloud.Example/remote.php/dav/calendars/me/\"" in values, "$values")
        assertTrue("caldav_account.caldav.username=\"me\"" in values, "$values")
        assertTrue("caldav_account.caldav-2.url=\"https://radicale.lan:5232/bob/tasks/\"" in values, "$values")
        assertTrue("caldav_account.caldav-2.username=\"bob\"" in values, "$values")
        assertTrue("calendar.caldav.account=\"caldav\"" in values, "$values")
        assertTrue("calendar.caldav.url=\"https://Cloud.Example/remote.php/dav/calendars/me/\"" in values, "the calendar keeps its URL")
        assertTrue("calendar.caldav.timeout=20.0" in values && "llm.openai.temperature=0.2" in values, "other values are kept")
        assertFalse(values.any { it.startsWith("calendar.caldav.username=") }, "the user name moved to the account")

        assertEquals("caldav", c.notes.caldavAccount)
        assertEquals("https://cloud.example/remote.php/dav/calendars/me/journal/", c.notes.caldavUrl)
        assertEquals("caldav-2", c.quicklist.caldavAccount)
        assertEquals("https://radicale.lan:5232/bob/tasks/", c.quicklist.caldavUrl)
        assertEquals(null, c.notes.legacyCaldavUsername)
        assertEquals(null, c.quicklist.legacyCaldavUsername)
        assertEquals(
            listOf(
                "providers.calendar.caldav.password=providers.caldav_account.caldav.password",
                "notes.caldav_password=providers.caldav_account.caldav.password",
                "quicklist.caldav_password=providers.caldav_account.caldav-2.password",
            ),
            c.providers.secretMoves,
        )
    }

    @Test
    fun navigateServersBecomeProviderValuesAndThePick() {
        val c = migrated()
        val values = c.providers.values
        listOf(
            "geocoder.nominatim.base_url=\"https://nominatim.lan\"",
            "router.valhalla.base_url=\"http://valhalla.lan:8002\"",
            "geocoder.nominatim.user_agent=\"NothingEven/0.1 (me@example.org)\"",
            "router.valhalla.user_agent=\"NothingEven/0.1 (me@example.org)\"",
            "map_tiles.raster.user_agent=\"NothingEven/0.1 (me@example.org)\"",
            "map_tiles.raster.url=\"https://tiles.lan/{z}/{x}/{y}.png\"",
            "map_tiles.raster.attribution=\"© me\"",
            "map_tiles.raster.osm_fallback=false",
            "map_tiles.raster.osm_per_minute=10",
        ).forEach { assertTrue(it in values, "$it in $values") }
        assertEquals(listOf("router=valhalla", "translate=libretranslate"), c.providers.selected)
        assertEquals(NavigationConfig(favorites = listOf("Home=10 Main St")), c.navigation, "only the app's behaviour stays")
        assertEquals(TerminalConfig(url = "http://192.168.1.20:3456", defaultProvider = "codex", name = "Work Mac"), c.terminal)
        assertEquals(emptyList(), c.problems())
    }

    @Test
    fun theMigratedFileHasNoOldKeysAndReadsBackUnchanged() {
        val c = migrated()
        val text = ConfigToml.encode(c)
        for (old in listOf("caldav_username", "geocoder_url", "router", "router_url", "tile_url", "tile_attribution", "osm_fallback", "user_agent")) {
            assertFalse(Regex("(?m)^\\s*$old\\s*=").containsMatchIn(text), "$old left in\n$text")
        }
        assertEquals(ConfigDecode.Ok(c), ConfigToml.decode(text))
    }

    @Test
    fun aHandWrittenP6FileMigratesToo() {
        val text = """
            schema_version = 2
            [notes]
            backend = "caldav_journal"
            caldav_url = "https://dav.lan/u/journal/"
            caldav_username = "u"
            [quicklist]
            backend = "caldav"
            caldav_url = "https://dav.lan/u/tasks/"
            caldav_username = "u"
            [navigation]
            router = "osrm"
            router_url = "http://osrm.lan:5000"
            osm_fallback = true
            osm_tiles_per_minute = 30
            tile_url = ""
        """.trimIndent()
        val c = migrated(text)
        assertEquals("caldav", c.notes.caldavAccount)
        assertEquals("caldav", c.quicklist.caldavAccount, "same server and user: one account")
        assertEquals(
            listOf("caldav_account.caldav.url=\"https://dav.lan/u/journal/\"", "caldav_account.caldav.username=\"u\"", "router.osrm.base_url=\"http://osrm.lan:5000\""),
            c.providers.values,
        )
        assertEquals(emptyList(), c.providers.selected, "the default router needs no pick")
    }

    @Test
    fun aDefaultP6FileGainsNothing() {
        assertEquals(ConfigDecode.Ok(AppConfig()), ConfigToml.decode(ConfigToml.encode(AppConfig(schemaVersion = 2))))
    }

    @Test
    fun theSecretsMoveAtStartAndTheOldOnesStay() = runTest {
        val store = Secrets(mutableMapOf("notes.caldav_password" to "n-pw", "quicklist.caldav_password" to "q-pw"))
        val pending = SecretMoves.apply(migrated().providers.secretMoves, store)
        assertEquals(emptyList(), pending)
        // The calendar had no password stored, so the Notes one (same account) fills it.
        assertEquals("n-pw", store.map["providers.caldav_account.caldav.password"])
        assertEquals("q-pw", store.map["providers.caldav_account.caldav-2.password"])
        assertEquals("n-pw", store.map["notes.caldav_password"], "the old secret is kept")
    }

    @Test
    fun aLockedStoreKeepsTheMovesForTheNextStart() = runTest {
        val moves = migrated().providers.secretMoves
        val locked = Secrets(mutableMapOf("notes.caldav_password" to "n-pw"), locked = true)
        assertEquals(moves, SecretMoves.apply(moves, locked))
        assertTrue(locked.map.keys.none { it.startsWith("providers.caldav_account") })
    }

    @Test
    fun aSecretAlreadyAtItsNewPlaceIsNotOverwritten() = runTest {
        val store = Secrets(mutableMapOf("providers.caldav_account.caldav.password" to "new", "notes.caldav_password" to "old"))
        assertEquals(emptyList(), SecretMoves.apply(listOf("notes.caldav_password=providers.caldav_account.caldav.password"), store))
        assertEquals("new", store.map["providers.caldav_account.caldav.password"])
        assertEquals(listOf("notes.caldav_password"), SecretMoves.sources(listOf("notes.caldav_password=x.y", "a=b"), "x.y"))
    }

    private class Secrets(val map: MutableMap<String, String>, private val locked: Boolean = false) : SecretStore {
        override suspend fun get(key: String): String? = if (locked) null else map[key]

        override suspend fun read(key: String): String? = if (locked) throw SecretStoreUnavailableException("locked") else map[key]

        override suspend fun put(key: String, value: String) {
            if (locked) throw SecretStoreUnavailableException("locked")
            map[key] = value
        }

        override suspend fun delete(key: String) {
            map.remove(key)
        }
    }
}
