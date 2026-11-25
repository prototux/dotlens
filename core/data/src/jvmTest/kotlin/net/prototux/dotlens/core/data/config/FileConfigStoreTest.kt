package net.prototux.dotlens.core.data.config

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class FileConfigStoreTest {
    private val dir: Path = createTempDirectory("dotlens-config")
    private val file: Path = dir.resolve("config.toml")
    private val clock = object : Clock {
        override fun now() = Instant.fromEpochMilliseconds(1_764_000_000_000)
    }

    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    @Test
    fun aMissingFileMeansDefaultsAndIsNotCreated() = runTest {
        val store = FileConfigStore.open(file, clock)
        assertEquals(AppConfig(), store.config.value)
        assertNull(store.loadProblem)
        assertFalse(Files.exists(file))
    }

    @Test
    fun updatesAreWrittenThenPublished() = runTest {
        val store = FileConfigStore.open(file, clock)
        val result = store.update { it.copy(display = it.display.copy(brightness = 70)) }
        assertIs<ConfigUpdate.Saved>(result)
        assertEquals(70, store.config.value.display.brightness)
        assertEquals(ConfigDecode.Ok(store.config.value), ConfigToml.decode(file.readText()))
        assertEquals(70, FileConfigStore.open(file, clock).config.value.display.brightness)
        assertEquals(listOf("config.toml"), dir.listDirectoryEntries().map { it.name }, "no temp file left")
    }

    @Test
    fun anInvalidUpdateChangesNothing() = runTest {
        val store = FileConfigStore.open(file, clock)
        store.update { it.copy(news = it.news.copy(maxItems = 3)) }
        val before = file.readText()
        val result = store.update { it.copy(display = it.display.copy(hudDepth = 9)) }
        assertEquals(ConfigUpdate.Invalid(listOf("display.hud_depth: 9 is outside 0..2")), result)
        assertEquals(before, file.readText())
        assertEquals(3, store.config.value.news.maxItems)
        assertNull(store.config.value.display.hudDepth)
    }

    @Test
    fun anUnusableFileIsKeptAsideNotOverwritten() = runTest {
        val broken = "schema_version = 1\n[display\nbrightness = 40\n"
        file.writeText(broken)
        val store = FileConfigStore.open(file, clock)
        assertIs<ConfigProblem.Syntax>(store.loadProblem)
        assertEquals(AppConfig(), store.config.value)
        assertEquals(broken, file.readText(), "opening does not touch it")

        assertIs<ConfigUpdate.Saved>(store.update { it })
        val aside = dir.resolve("config.toml.unused-1764000000000")
        assertEquals(broken, aside.readText())
        assertIs<ConfigDecode.Ok>(ConfigToml.decode(file.readText()))

        store.update { it.copy(news = it.news.copy(maxItems = 2)) }
        assertEquals(2, dir.listDirectoryEntries().size, "kept aside once")
    }

    @Test
    fun aV1FileIsReportedForImport() = runTest {
        file.writeText("[display]\nbrightness = 40\n")
        assertEquals(ConfigProblem.NoSchemaVersion, FileConfigStore.open(file, clock).loadProblem)
    }

    @Test
    fun concurrentUpdatesAreSerialised() = runTest {
        val store = FileConfigStore.open(file, clock)
        val jobs = (1..20).map { async { store.update { c -> c.copy(news = c.news.copy(maxItems = c.news.maxItems + 1)) } } }
        jobs.forEach { it.await() }
        assertEquals(12 + 20, store.config.value.news.maxItems)
        assertTrue(file.readText().contains(Regex("""max_items\s*=\s*32""")))
    }
}
