package net.prototux.dotlens.core.data.db

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers

/** The Android database: the framework SQLite in the app's private database directory. */
object AndroidDatabase {
    const val FILE_NAME = "dotlens.db"

    /**
     * Opens (creating or migrating on first use) the app's database. Android's open helper refuses a newer
     * file (downgrade) with an SQLiteException on the first query.
     */
    fun open(context: Context, name: String = FILE_NAME, io: CoroutineContext = Dispatchers.IO): AppDatabase {
        val callback = object : AndroidSqliteDriver.Callback(DotLensDatabase.Schema) {
            // Off by default on Android; ai_turn rows go with their session (ON DELETE CASCADE).
            override fun onConfigure(db: SupportSQLiteDatabase) {
                db.setForeignKeyConstraintsEnabled(true)
            }
        }
        return AppDatabase(AndroidSqliteDriver(DotLensDatabase.Schema, context.applicationContext, name, callback = callback), io)
    }
}
