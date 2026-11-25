package net.prototux.dotlens.platform.desktop

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppDirsTest {
    private val root: Path = createTempDirectory("dotlens-dirs")
    private val env = mapOf(
        "XDG_CONFIG_HOME" to root.resolve("config").toString(),
        "XDG_DATA_HOME" to root.resolve("share").toString(),
        "XDG_STATE_HOME" to root.resolve("state").toString(),
    )
    private val dirs = AppDirs(env::get)
    private val log = mutableListOf<String>()

    @AfterTest
    fun cleanUp() {
        root.toFile().deleteRecursively()
    }

    private fun legacy(base: String, file: String, text: String) =
        root.resolve(base).resolve(AppDirs.LEGACY_NAME).also(Files::createDirectories).resolve(file).writeText(text)

    @Test
    fun theXdgVariablesNameTheDirectories() {
        assertEquals(root.resolve("config/dotlens/config.toml"), dirs.configFile)
        assertEquals(root.resolve("share/dotlens"), dirs.data)
        assertEquals(root.resolve("state/dotlens"), dirs.state)
    }

    @Test
    fun theCodenameDirectoriesMoveOnceWithTheDatabaseRenamed() {
        legacy("config", "config.toml", "[ui]\n")
        legacy("share", "pairing.json", "{}")
        legacy("share", AppDirs.LEGACY_DB, "db")
        legacy("share", AppDirs.LEGACY_DB + "-wal", "wal")
        legacy("state", "window.properties", "w=1")

        assertEquals(3, dirs.migrateFromCodename(log::add))
        assertEquals("[ui]\n", dirs.configFile.readText())
        assertEquals("{}", dirs.data.resolve("pairing.json").readText())
        assertEquals("db", dirs.data.resolve("dotlens.db").readText())
        assertEquals("wal", dirs.data.resolve("dotlens.db-wal").readText())
        assertFalse(Files.exists(dirs.data.resolve(AppDirs.LEGACY_DB)))
        assertEquals("w=1", dirs.state.resolve("window.properties").readText())
        assertFalse(Files.exists(root.resolve("share").resolve(AppDirs.LEGACY_NAME)))
        assertEquals(4, log.size, "$log")

        log.clear()
        assertEquals(0, dirs.migrateFromCodename(log::add))
        assertTrue(log.isEmpty(), "$log")
    }

    @Test
    fun anExistingNewDirectoryIsNeverOverwritten() {
        legacy("share", "pairing.json", "old")
        Files.createDirectories(dirs.data)
        dirs.data.resolve("pairing.json").writeText("new")

        assertEquals(0, dirs.migrateFromCodename(log::add))
        assertEquals("new", dirs.data.resolve("pairing.json").readText())
        assertEquals("old", root.resolve("share").resolve(AppDirs.LEGACY_NAME).resolve("pairing.json").readText())
        assertTrue(log.single().contains("left in place"), "$log")
    }

    @Test
    fun nothingToMoveLogsNothing() {
        assertEquals(0, dirs.migrateFromCodename(log::add))
        assertTrue(log.isEmpty())
    }
}
