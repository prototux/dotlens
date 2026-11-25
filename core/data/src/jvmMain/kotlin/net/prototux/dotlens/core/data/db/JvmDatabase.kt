package net.prototux.nothingeven.core.data.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.Properties
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers

/** The desktop database: SQLite through JDBC. */
object JvmDatabase {
    const val FILE_NAME = "nothingeven.db"

    /**
     * Opens [file], creating the schema or migrating it to [AppDatabase.SCHEMA_VERSION] (SQLite `user_version`);
     * null opens a private in-memory database (tests). Throws [DatabaseTooNewException] for a newer file and
     * [java.sql.SQLException] when SQLite cannot open it.
     */
    fun open(file: Path?, io: CoroutineContext = Dispatchers.IO): AppDatabase {
        val url = if (file == null) {
            JdbcSqliteDriver.IN_MEMORY
        } else {
            ownerOnly(file.toAbsolutePath())
            "jdbc:sqlite:${file.toAbsolutePath()}"
        }
        val properties = Properties().apply { put("foreign_keys", "true") }
        return AppDatabase(JdbcSqliteDriver(url, properties, NeDatabase.Schema), io)
    }

    /**
     * The history holds what the wearer said: the directory is created 0700 and the file 0600 before SQLite
     * opens it (P4 review: both were world-readable under the default umask). An existing file is narrowed too;
     * SQLite's journal files take the main file's mode. No-op where POSIX permissions are not supported.
     */
    private fun ownerOnly(file: Path) {
        val posix = file.fileSystem.supportedFileAttributeViews().contains("posix")
        val dir = file.parent
        if (dir != null && !Files.isDirectory(dir)) {
            if (posix) Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(DIR_MODE)) else Files.createDirectories(dir)
        }
        if (!posix) return
        if (Files.notExists(file)) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(FILE_MODE))
        } else {
            Files.setPosixFilePermissions(file, FILE_MODE)
        }
    }

    private val DIR_MODE = PosixFilePermissions.fromString("rwx------")
    private val FILE_MODE = PosixFilePermissions.fromString("rw-------")
}
