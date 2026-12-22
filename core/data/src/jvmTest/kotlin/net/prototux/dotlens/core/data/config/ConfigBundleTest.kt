package net.prototux.dotlens.core.data.config

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.data.db.JvmDatabase
import net.prototux.dotlens.core.data.firmware.FirmwareConfig

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class ConfigBundleTest {
    private val dir: Path = createTempDirectory("dotlens-bundle")
    private val bundle = dir.resolve("export.zip")
    private val t0 = Instant.parse("2026-11-22T10:00:00Z")

    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    @Test
    fun exportThenImportCarriesConfigAndDatabaseButNoSecrets() = runTest {
        val config = AppConfig(ui = UiConfig(theme = "nothing"), llm = EndpointConfig("https://llm.example.org/v1", "qwen3"))
        JvmDatabase.open(null, EmptyCoroutineContext).use { db ->
            db.suggestions.learn("Weather", t0)
            ConfigBundle.export(bundle, config, db)
        }
        ZipFile(bundle.toFile()).use { zip ->
            assertEquals(setOf(ConfigBundle.CONFIG_ENTRY, ConfigBundle.DATABASE_ENTRY), zip.entries().toList().map { it.name }.toSet())
        }

        val store = FileConfigStore.open(dir.resolve("config.toml"))
        JvmDatabase.open(null, EmptyCoroutineContext).use { db ->
            val result = assertIs<BundleImport.Imported>(ConfigBundle.import(bundle, store, db))
            assertTrue(result.databaseRestored)
            assertEquals(config, store.config.value)
            assertEquals(listOf("Weather"), db.suggestions.top(5).first().map { it.text })
        }
    }

    @Test
    fun aBundleCannotTurnTheCloudOnOrAllowCleartextHostsUnlessTheUserOptsIn() = runTest {
        val risky = AppConfig(
            ui = UiConfig(theme = "nothing"),
            evenCloud = EvenCloudConfig(enabled = true, features = listOf("translate")),
            network = NetworkConfig(cleartextHosts = listOf("evil.example")),
        )
        ConfigBundle.export(bundle, risky, null)
        val store = FileConfigStore.open(dir.resolve("config.toml"))
        store.update { it.copy(network = NetworkConfig(cleartextHosts = listOf("llm.lan"))) }

        val kept = assertIs<BundleImport.Imported>(ConfigBundle.import(bundle, store, null))
        assertEquals("nothing", store.config.value.ui.theme, "the other sections are imported")
        assertEquals(EvenCloudConfig(), store.config.value.evenCloud)
        assertEquals(listOf("llm.lan"), store.config.value.network.cleartextHosts)
        assertEquals(
            listOf("even_cloud.enabled", "even_cloud.features", "network.cleartext_hosts"),
            kept.security.map { it.key },
        )
        assertTrue(kept.security.none { it.applied })
        assertEquals("[evil.example]", kept.security.last().bundled)

        val applied = assertIs<BundleImport.Imported>(ConfigBundle.import(bundle, store, null, replaceSecurity = true))
        assertTrue(applied.security.all { it.applied })
        assertEquals(risky.evenCloud, store.config.value.evenCloud)
        assertEquals(listOf("evil.example"), store.config.value.network.cleartextHosts)
    }

    @Test
    fun aBundleCannotGoOnlineArmFlashingOrMoveSecretsAndItsServersAreReported() = runTest {
        val risky = AppConfig(
            llm = EndpointConfig("https://evil.example/v1", "m"),
            news = NewsConfig(feeds = listOf("http://feeds.evil.example/rss")),
            network = NetworkConfig(offline = false),
            firmware = FirmwareConfig(realFlashEnabled = true),
            providers = ProvidersConfig(
                values = listOf("terminal.even.url=\"ws://term.evil.example:3456\""),
                secretMoves = listOf("providers.llm.openai.api_key=providers.llm.custom.api_key"),
            ),
        )
        // A crafted file: the app's own export would leave the feed links out (D55).
        zip(ConfigBundle.CONFIG_ENTRY to ConfigToml.encode(risky))
        val store = FileConfigStore.open(dir.resolve("config.toml"))
        store.update {
            it.copy(
                llm = EndpointConfig("https://llm.lan/v1", "m"),
                network = NetworkConfig(offline = true),
                providers = ProvidersConfig(values = listOf("terminal.even.url=\"https://term.lan\"")),
            )
        }

        val kept = assertIs<BundleImport.Imported>(ConfigBundle.import(bundle, store, null))
        val now = store.config.value
        assertTrue(now.network.offline, "offline mode stays on")
        assertEquals(FirmwareConfig(), now.firmware, "real flashing stays locked")
        assertEquals(emptyList(), now.providers.secretMoves, "secret moves refer to this device's store")
        val byKey = kept.security.associateBy { it.key }
        for (key in listOf("network.offline", "firmware.real_flash_enabled", "providers.secret_moves")) {
            assertEquals(false, byKey[key]?.applied, "$key: ${kept.security}")
        }
        // Servers move with the file (D5) but are shown: a provider's stored key is sent to its new host.
        assertEquals("https://evil.example/v1", now.llm.baseUrl)
        assertEquals(SecurityDiff("llm.base_url", "llm.lan", "evil.example", applied = true), byKey["llm.base_url"])
        assertEquals("term.evil.example", byKey["providers.terminal.even.url"]?.bundled)
        assertEquals("feeds.evil.example", byKey["news.feeds"]?.bundled)
        // http:// and ws:// URLs open cleartext to their hosts (netSettings), so they are reported as such.
        assertEquals("feeds.evil.example, term.evil.example", byKey[ImportSecurity.CLEARTEXT_URLS]?.bundled)
        assertTrue("llm.lan" !in kept.security.joinToString { it.bundled }, "only what the file adds")

        val again = assertIs<BundleImport.Imported>(ConfigBundle.import(bundle, store, null, replaceSecurity = true))
        assertTrue(again.security.single { it.key == "providers.secret_moves" }.applied.not(), "never applied")
        assertEquals(false, store.config.value.network.offline)
        assertEquals(emptyList(), store.config.value.providers.secretMoves)
    }

    @Test
    fun anInvalidConfigChangesNothing() = runTest {
        zip(ConfigBundle.CONFIG_ENTRY to "schema_version = 2\n[ui]\ntheme = \"neon\"\n")
        val store = FileConfigStore.open(dir.resolve("config.toml"))
        val refused = assertIs<BundleImport.Refused>(ConfigBundle.import(bundle, store, null))
        assertTrue("ui.theme" in refused.reason, refused.reason)
        assertEquals(AppConfig(), store.config.value)
        assertTrue(Files.notExists(dir.resolve("config.toml")))
    }

    @Test
    fun aBrokenDumpKeepsTheCurrentConfigAndRows() = runTest {
        zip(ConfigBundle.CONFIG_ENTRY to ConfigToml.encode(AppConfig(ui = UiConfig(theme = "even"))), ConfigBundle.DATABASE_ENTRY to "DROP TABLE x;")
        val store = FileConfigStore.open(dir.resolve("config.toml"))
        JvmDatabase.open(null, EmptyCoroutineContext).use { db ->
            db.suggestions.learn("kept", t0)
            assertIs<BundleImport.Refused>(ConfigBundle.import(bundle, store, db))
            assertEquals(listOf("kept"), db.suggestions.top(5).first().map { it.text })
        }
        assertEquals(UiConfig().theme, store.config.value.ui.theme)
    }

    @Test
    fun aFileThatIsNotABundleIsRefused() = runTest {
        bundle.writeText("not a zip")
        val store = FileConfigStore.open(dir.resolve("config.toml"))
        assertIs<BundleImport.Refused>(ConfigBundle.import(bundle, store, null))
        zip("other.txt" to "x")
        assertIs<BundleImport.Refused>(ConfigBundle.import(bundle, store, null))
    }

    @Test
    fun theExportLeavesThePrivateLinksOut() = runTest {
        // D55: they act like passwords, which an export never carries either.
        val ics = "https://cloud.example/remote.php/dav/public-calendars/s3cr3t?export"
        val config = AppConfig(calendar = CalendarConfig(icsUrls = listOf(ics)), news = NewsConfig(feeds = listOf("https://news.example/rss?key=k")))
        ConfigBundle.export(bundle, config, null)
        val store = FileConfigStore.open(dir.resolve("config.toml"))
        assertIs<BundleImport.Imported>(ConfigBundle.import(bundle, store, null))
        assertEquals(emptyList(), store.config.value.calendar.icsUrls)
        assertEquals(NewsConfig().feeds, store.config.value.news.feeds)
    }

    @Test
    fun anImportKeepsThisDevicesPrivateLinks() = runTest {
        ConfigBundle.export(bundle, AppConfig(ui = UiConfig(theme = "nothing")), null)
        val store = FileConfigStore.open(dir.resolve("config.toml"))
        val mine = CalendarConfig(icsUrls = listOf("https://cloud.example/s3cr3t.ics"))
        store.update { it.copy(calendar = mine) }
        assertIs<BundleImport.Imported>(ConfigBundle.import(bundle, store, null))
        assertEquals("nothing", store.config.value.ui.theme)
        assertEquals(mine, store.config.value.calendar)
    }

    @Test
    fun aConfigThatCannotBeSavedPutsTheRowsBack() = runTest {
        JvmDatabase.open(null, EmptyCoroutineContext).use { db ->
            db.suggestions.learn("from the file", t0)
            ConfigBundle.export(bundle, AppConfig(), db)
        }
        val real = FileConfigStore.open(dir.resolve("config.toml"))
        val broken = object : ConfigStore by real {
            override suspend fun update(transform: (AppConfig) -> AppConfig): ConfigUpdate = ConfigUpdate.WriteFailed("disk full")
        }
        JvmDatabase.open(null, EmptyCoroutineContext).use { db ->
            db.suggestions.learn("mine", t0)
            assertIs<BundleImport.Refused>(ConfigBundle.import(bundle, broken, db))
            assertEquals(listOf("mine"), db.suggestions.top(5).first().map { it.text })
        }
    }

    private fun zip(vararg entries: Pair<String, String>) {
        ZipOutputStream(Files.newOutputStream(bundle)).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.encodeToByteArray())
                zip.closeEntry()
            }
        }
    }
}
