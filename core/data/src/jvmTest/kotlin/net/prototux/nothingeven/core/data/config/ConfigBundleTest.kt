package net.prototux.nothingeven.core.data.config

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
import net.prototux.nothingeven.core.data.db.JvmDatabase

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class ConfigBundleTest {
    private val dir: Path = createTempDirectory("ne-bundle")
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
        assertEquals("material", store.config.value.ui.theme)
    }

    @Test
    fun aFileThatIsNotABundleIsRefused() = runTest {
        bundle.writeText("not a zip")
        val store = FileConfigStore.open(dir.resolve("config.toml"))
        assertIs<BundleImport.Refused>(ConfigBundle.import(bundle, store, null))
        zip("other.txt" to "x")
        assertIs<BundleImport.Refused>(ConfigBundle.import(bundle, store, null))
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
