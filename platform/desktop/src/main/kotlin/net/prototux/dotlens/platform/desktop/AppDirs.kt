package net.prototux.dotlens.platform.desktop

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import net.prototux.dotlens.core.data.db.JvmDatabase

/**
 * Where the desktop app and the `dotlens` CLI keep their files (XDG Base Directory spec): `$XDG_CONFIG_HOME/dotlens`
 * (config.toml), `$XDG_DATA_HOME/dotlens` (database, pairing, secrets file, metrics, firmware) and
 * `$XDG_STATE_HOME/dotlens` (window state), each falling back to the spec's default under the home directory.
 *
 * [migrateFromCodename] moves the directories of the retired codename (D59) once.
 */
class AppDirs(private val env: (String) -> String? = System::getenv) {
    val config: Path get() = base("XDG_CONFIG_HOME", ".config").resolve(NAME)
    val data: Path get() = base("XDG_DATA_HOME", ".local", "share").resolve(NAME)
    val state: Path get() = base("XDG_STATE_HOME", ".local", "state").resolve(NAME)
    val configFile: Path get() = config.resolve("config.toml")

    /**
     * Moves each `…/nothingeven` directory to `…/dotlens` when the new one does not exist yet, and renames the
     * database file inside the data directory. Never merges or overwrites: if both exist, the old one is left alone
     * and reported. Each move or failure is reported to [log]; returns the number of directories moved.
     */
    fun migrateFromCodename(log: (String) -> Unit): Int {
        var moved = 0
        for ((key, parts) in BASES) {
            val base = base(key, *parts)
            val old = base.resolve(LEGACY_NAME)
            val new = base.resolve(NAME)
            if (!Files.isDirectory(old)) continue
            if (Files.exists(new)) {
                log("dirs: $old left in place: $new already exists (move what you need by hand)")
                continue
            }
            try {
                Files.move(old, new)
                moved++
                log("dirs: moved $old to $new (the app was renamed to DotLens)")
            } catch (e: IOException) {
                log("dirs: could not move $old to $new: ${e.message}")
            }
        }
        renameLegacyDatabase(log)
        return moved
    }

    /** The database and its SQLite side files (journal, WAL), only when no new database exists. */
    private fun renameLegacyDatabase(log: (String) -> Unit) {
        val newDb = data.resolve(JvmDatabase.FILE_NAME)
        if (!Files.exists(data.resolve(LEGACY_DB)) || Files.exists(newDb)) return
        for (suffix in listOf("", "-journal", "-wal", "-shm")) {
            val old = data.resolve(LEGACY_DB + suffix)
            if (!Files.exists(old)) continue
            try {
                Files.move(old, data.resolve(JvmDatabase.FILE_NAME + suffix))
            } catch (e: IOException) {
                log("dirs: could not rename $old: ${e.message}")
                return
            }
        }
        log("dirs: renamed the database $LEGACY_DB to ${JvmDatabase.FILE_NAME}")
    }

    private fun base(key: String, vararg fallback: String): Path =
        env(key)?.takeIf { it.isNotBlank() }?.let { Paths.get(it) } ?: Paths.get(System.getProperty("user.home"), *fallback)

    companion object {
        const val NAME = "dotlens"

        /** The directory name used before the rename to DotLens (D59), only read by [migrateFromCodename]. */
        const val LEGACY_NAME = "nothingeven"
        const val LEGACY_DB = "nothingeven.db"

        private val BASES = listOf(
            "XDG_CONFIG_HOME" to arrayOf(".config"),
            "XDG_DATA_HOME" to arrayOf(".local", "share"),
            "XDG_STATE_HOME" to arrayOf(".local", "state"),
        )
    }
}
