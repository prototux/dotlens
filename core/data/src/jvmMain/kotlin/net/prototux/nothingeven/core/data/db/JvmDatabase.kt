package net.prototux.nothingeven.core.data.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.nio.file.Files
import java.nio.file.Path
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
            file.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            "jdbc:sqlite:${file.toAbsolutePath()}"
        }
        val properties = Properties().apply { put("foreign_keys", "true") }
        return AppDatabase(JdbcSqliteDriver(url, properties, NeDatabase.Schema), io)
    }
}
