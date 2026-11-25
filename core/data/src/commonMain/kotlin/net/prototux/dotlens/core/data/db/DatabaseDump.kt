package net.prototux.dotlens.core.data.db

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver

/** Why a dump was refused; nothing was changed. */
class DumpException(message: String) : IllegalArgumentException(message)

/**
 * The database part of the config export (decision D5: zip of TOML + SQLite dump): one `INSERT` per row,
 * values written by SQLite's own `quote()`. `unknown_frame` is left out: it can hold transcripts and has its own
 * on-request export (D23).
 *
 * [restore] runs nothing but `INSERT INTO <table>(<columns>) VALUES(<literals>)` into the [TABLES], so a
 * doctored dump cannot drop tables, attach files or call functions; the schema must be the app's own version.
 */
internal object DatabaseDump {
    private const val HEADER = "-- DotLens database dump"

    /** The header of dumps exported before the rename to DotLens (D59); still restored. */
    internal const val LEGACY_HEADER = "-- NothingEven database dump"
    private const val VERSION_PREFIX = "-- schema_version "

    /** Parents before children: the delete order is the reverse. */
    val TABLES = listOf(
        "ai_session", "ai_turn", "suggestion", "health_sample", "note", "note_outbox", "note_pin", "quicklist", "script",
        "conversate_session", "cue", "kb_doc", "kb_chunk",
    )

    fun write(driver: SqlDriver, out: Appendable) {
        out.append(HEADER).append('\n').append(VERSION_PREFIX).append(AppDatabase.userVersion(driver).toString()).append('\n')
        for (table in TABLES) {
            val columns = columns(driver, table)
            val values = columns.joinToString(" || ',' || ") { "quote(\"$it\")" }
            val prefix = "INSERT INTO $table(${columns.joinToString(",")}) VALUES("
            driver.executeQuery(null, "SELECT $values FROM $table ORDER BY rowid", { c ->
                while (c.next().value) out.append(prefix).append(c.getString(0)).append(");\n")
                QueryResult.Value(Unit)
            }, 0)
        }
    }

    fun restore(driver: SqlDriver, transacter: Transacter, dump: String) {
        val firstEnd = dump.indexOf('\n')
        val secondEnd = if (firstEnd < 0) -1 else dump.indexOf('\n', firstEnd + 1)
        if (firstEnd < 0 || dump.substring(0, firstEnd) !in setOf(HEADER, LEGACY_HEADER)) throw DumpException("not a DotLens database dump")
        val versionLine = if (secondEnd < 0) dump.substring(firstEnd + 1) else dump.substring(firstEnd + 1, secondEnd)
        val version = versionLine.removePrefix(VERSION_PREFIX).takeIf { it != versionLine }?.toLongOrNull()
            ?: throw DumpException("the dump has no schema_version")
        val ours = AppDatabase.userVersion(driver)
        if (version != ours) throw DumpException("the dump is schema $version, this app's database is $ours")
        val statements = if (secondEnd < 0) emptyList() else split(dump.substring(secondEnd + 1))
        statements.forEach(::requirePlainInsert)
        transacter.transaction {
            TABLES.asReversed().forEach { driver.execute(null, "DELETE FROM $it", 0) }
            statements.forEach { driver.execute(null, it, 0) }
        }
        driver.notifyListeners(*TABLES.toTypedArray())
    }

    private fun columns(driver: SqlDriver, table: String): List<String> =
        driver.executeQuery(null, "PRAGMA table_info($table)", { c ->
            val names = mutableListOf<String>()
            while (c.next().value) names += c.getString(1)!!
            QueryResult.Value(names)
        }, 0).value

    /** Statements without their `;`; a `;` or newline inside a quoted value is part of the value. */
    internal fun split(body: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        for (ch in body) {
            // A doubled '' inside a value toggles twice, so it stays quoted.
            if (ch == '\'') quoted = !quoted
            if (ch == ';' && !quoted) {
                current.toString().trim().takeIf { it.isNotEmpty() }?.let(out::add)
                current.clear()
            } else {
                current.append(ch)
            }
        }
        if (quoted) throw DumpException("unterminated quoted value")
        if (current.isNotBlank()) throw DumpException("the dump ends without ';'")
        return out
    }

    private fun requirePlainInsert(statement: String) {
        val m = INSERT.matchEntire(statement) ?: throw DumpException("not a plain INSERT: ${statement.take(60)}")
        if (m.groupValues[1] !in TABLES) throw DumpException("unknown table ${m.groupValues[1]}")
    }

    // Possessive quantifiers: a long text value must not recurse once per character in the regex engine.
    private const val LITERAL = """(?:NULL|-?\d++(?:\.\d++)?(?:[eE][-+]?\d++)?|'(?:[^']++|'')*+'|X'[0-9A-Fa-f]*+')"""
    private val INSERT = Regex("""INSERT INTO ([a-z_]+)\([a-z_]+(?:,[a-z_]+)*\) VALUES\($LITERAL(?:,$LITERAL)*\)""", RegexOption.DOT_MATCHES_ALL)
}
