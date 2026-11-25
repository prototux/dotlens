package net.prototux.nothingeven.core.data.db.conversate

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver

/**
 * The full-text index over `kb_chunk` (D7: FTS5), created on first use: `kb_chunk_fts` holds each chunk's text
 * under the chunk's id as rowid. FTS5 where SQLite has it (sqlite-jdbc does), else FTS4 (Android's framework
 * SQLite has shipped FTS3/4 for years; FTS5 there is unverified), else none and [match] returns null so the
 * caller scans. Not thread-safe: the repository calls it on its one IO context.
 */
internal class KbIndex(private val driver: SqlDriver) {
    enum class Module { Fts5, Fts4, None }

    private var module: Module? = null

    fun module(): Module = module ?: open().also { module = it }

    fun add(chunkId: Long, text: String) {
        if (module() == Module.None) return
        driver.execute(null, "INSERT INTO $TABLE(rowid, text) VALUES (?, ?)", 2) {
            bindLong(0, chunkId)
            bindString(1, text)
        }
    }

    fun remove(chunkIds: List<Long>) {
        if (module() == Module.None) return
        for (id in chunkIds) driver.execute(null, "DELETE FROM $TABLE WHERE rowid = ?", 1) { bindLong(0, id) }
    }

    /** Rebuilds the index from `kb_chunk` (after a restore replaced the chunks underneath it). */
    fun rebuild() {
        if (module() == Module.None) return
        driver.execute(null, "DELETE FROM $TABLE", 0)
        driver.execute(null, FILL, 0)
    }

    /** Chunk ids matching any of [terms], best first where the module ranks; null without a full-text module. */
    fun match(terms: List<String>, limit: Int): List<Long>? {
        val m = module()
        if (m == Module.None) return null
        if (terms.isEmpty()) return emptyList()
        val query = terms.joinToString(" OR ") { "\"" + it.replace("\"", "\"\"") + "\"" }
        val order = if (m == Module.Fts5) " ORDER BY rank" else ""
        return driver.executeQuery(null, "SELECT rowid FROM $TABLE WHERE $TABLE MATCH ?$order LIMIT ?", { c ->
            val ids = mutableListOf<Long>()
            while (c.next().value) c.getLong(0)?.let { ids += it }
            QueryResult.Value(ids)
        }, 2) {
            bindString(0, query)
            bindLong(1, limit.toLong())
        }.value
    }

    private fun open(): Module {
        existing()?.let { return it }
        for ((module, ddl) in CREATE) {
            val ok = try {
                driver.execute(null, ddl, 0)
                true
            } catch (e: Exception) {
                // "no such module": this SQLite lacks it; try the next one.
                false
            }
            if (ok) {
                driver.execute(null, FILL, 0)
                return module
            }
        }
        return Module.None
    }

    /** The module of an index made by an earlier run, from its `CREATE` statement. */
    private fun existing(): Module? {
        val sql = driver.executeQuery(null, "SELECT sql FROM sqlite_master WHERE name = ?", { c ->
            QueryResult.Value(if (c.next().value) c.getString(0) else null)
        }, 1) { bindString(0, TABLE) }.value ?: return null
        return if ("fts5" in sql.lowercase()) Module.Fts5 else Module.Fts4
    }

    companion object {
        const val TABLE = "kb_chunk_fts"
        private const val FILL = "INSERT INTO $TABLE(rowid, text) SELECT id, heading || ' ' || text FROM kb_chunk"

        private val CREATE = listOf(
            Module.Fts5 to "CREATE VIRTUAL TABLE $TABLE USING fts5(text, tokenize = 'unicode61 remove_diacritics 2')",
            Module.Fts4 to "CREATE VIRTUAL TABLE $TABLE USING fts4(text, tokenize=unicode61)",
            Module.Fts4 to "CREATE VIRTUAL TABLE $TABLE USING fts4(text)",
        )
    }
}
