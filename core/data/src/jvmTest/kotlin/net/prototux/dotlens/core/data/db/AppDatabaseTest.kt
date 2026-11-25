package net.prototux.dotlens.core.data.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.device.HealthMetric
import net.prototux.dotlens.core.device.HealthRecord
import net.prototux.dotlens.core.device.UnknownFrame

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class AppDatabaseTest {
    private val db = JvmDatabase.open(null, EmptyCoroutineContext)
    private val t0 = Instant.parse("2026-11-22T10:00:00Z")
    private val dir: Path = createTempDirectory("dotlens-db")

    @AfterTest
    fun cleanUp() {
        db.close()
        dir.deleteRecursively()
    }

    @Test
    fun historyPagesAcrossSessionsInBothDirections() = runTest {
        val h = db.history
        val first = h.startSession("pipeline", t0)
        val ask = h.addTurn(first, turnId = 1, TurnKind.Ask, "weather?", t0)
        val reply = h.addTurn(first, turnId = 1, TurnKind.Reply, "Sun", t0 + 1.minutes)
        h.setText(reply, "Sunny, 18 °C")
        val second = h.startSession("lapin", t0 + 1.hours)
        val card = h.addTurn(second, turnId = 1, TurnKind.Skill, "Brightness 50 %", t0 + 1.hours, skillJson = """{"valueUi":50}""")

        assertEquals(listOf(card, reply, ask), h.page(null, PageDirection.Older, 10).map { it.id })
        assertEquals(listOf(ask), h.page(reply, PageDirection.Older, 10).map { it.id })
        assertEquals(listOf(reply), h.page(ask, PageDirection.Newer, 1).map { it.id })
        assertEquals("Sunny, 18 °C", h.turns(first).first().last().text)
        assertEquals(TurnKind.Skill, h.turns(second).first().single().kind)

        val sessions = h.sessions(limit = 10).first()
        assertEquals(listOf(second, first), sessions.map { it.id })
        assertEquals(2L, sessions.last().turns)
        assertEquals(t0 + 1.minutes, sessions.last().lastAt)
        assertEquals(listOf(first), h.sessions(limit = 10, beforeId = second).first().map { it.id })
    }

    @Test
    fun aTurnIsReplacedAsAWholeAndSessionsAreFoundByText() = runTest {
        val h = db.history
        assertEquals(0L, h.lastTurnId())
        val s1 = h.startSession("pipeline", t0, title = "100% sure?")
        h.replaceTurn(s1, turnId = 7, t0, listOf(TurnKind.Ask to "weather?", TurnKind.Reply to "Sun"))
        h.replaceTurn(s1, turnId = 7, t0, listOf(TurnKind.Ask to "weather in Lyon?", TurnKind.Reply to "Rain"))
        val s2 = h.startSession("pipeline", t0 + 1.hours)
        h.replaceTurn(s2, turnId = 8, t0 + 1.hours, listOf(TurnKind.Ask to "time?", TurnKind.Prompt to "ServerError"))

        assertEquals(7L, h.lastTurnId() - 1)
        assertEquals(listOf("weather in Lyon?", "Rain"), h.turnRecords(7).map { it.text })
        assertEquals(listOf(s1), h.search("lyon", 10).first().map { it.id }, "LIKE ignores ASCII case")
        assertEquals(listOf(s1), h.search("100%", 10).first().map { it.id })
        assertEquals(emptyList(), h.search("1000%", 10).first(), "% is a literal, not a wildcard")
        assertEquals(listOf(s2, s1), h.search("", 10).first().map { it.id })
        assertEquals(listOf(s2), h.sessionsAfter(s1, 10).map { it.id })
        assertEquals(2L, h.session(s1)!!.turns)
        assertNull(h.session(s2 + 1))

        h.deleteTurnRecords(7)
        assertEquals(0L, h.session(s1)!!.turns)
    }

    @Test
    fun deletingASessionDeletesItsRecordsAndForeignKeysAreOn() = runTest {
        val h = db.history
        val s = h.startSession("pipeline", t0)
        h.addTurn(s, 1, TurnKind.Ask, "q", t0)
        h.deleteSession(s)
        assertTrue(h.page(null, PageDirection.Older, 10).isEmpty())
        assertFailsWith<Exception> { h.addTurn(sessionId = 999, turnId = 1, kind = TurnKind.Ask, text = "orphan", at = t0) }
    }

    @Test
    fun suggestionsRankPinnedThenMostAskedThenRecent() = runTest {
        val s = db.suggestions
        s.learn("What's on today?", t0)
        s.learn(" Weather tomorrow ", t0)
        s.learn("Weather tomorrow", t0 + 1.minutes)
        s.learn("   ", t0)
        val top = s.top(10).first()
        assertEquals(listOf("Weather tomorrow", "What's on today?"), top.map { it.text })
        assertEquals(2L, top.first().useCount)

        val today = top.last().id
        s.setPinned(today, true)
        assertEquals(today, s.top(10).first().first().id)
        s.used(today, t0 + 2.minutes)
        assertEquals(t0 + 2.minutes, s.byId(today)?.lastUsed)
        s.delete(today)
        assertNull(s.byId(today))
    }

    @Test
    fun aResyncedHealthBucketReplacesTheStoredOne() = runTest {
        val bucket = HealthRecord(HealthMetric.HeartRate, t0, 1.hours, avg = 60.0, max = 80.0, min = 50.0)
        db.health.save(listOf(bucket, HealthRecord(HealthMetric.Steps, t0, 10.minutes, avg = 300.0)))
        db.health.save(listOf(bucket.copy(avg = 62.0)))
        val stored = db.health.records(HealthMetric.HeartRate, t0, t0 + 1.hours).first()
        assertEquals(listOf(bucket.copy(avg = 62.0)), stored)
        db.health.prune(before = t0 + 1.minutes)
        assertTrue(db.health.records(HealthMetric.Steps, t0, t0 + 1.hours).first().isEmpty())
    }

    @Test
    fun unknownFramesAreCappedOldestFirst() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { DotLensDatabase.Schema.create(it) }
        val log = DbUnknownLog(DotLensDatabase(driver), EmptyCoroutineContext, capBytes = 10)
        repeat(4) { i -> log.record(UnknownFrame(t0 + i.minutes, GlassesModel.G2, 0x20, i, "2.4.1", ByteArray(4) { i.toByte() })) }
        val kept = log.all()
        assertEquals(listOf(2, 3), kept.map { it.command }, "10 bytes hold two 4-byte frames")
        assertEquals(listOf<Byte>(3, 3, 3, 3), kept.last().raw.toList())
        log.clear()
        assertTrue(log.recent(10).first().isEmpty())
        driver.close()
    }

    @Test
    fun aDumpRestoresIntoAnotherDatabaseAndSkipsUnknownFrames() = runTest {
        val s = db.history.startSession("pipeline", t0, title = "it's; a\n'title'")
        db.history.addTurn(s, 1, TurnKind.Ask, "x", t0)
        db.suggestions.learn("Weather", t0)
        db.health.save(listOf(HealthRecord(HealthMetric.SpO2, t0, 1.hours, 97.5, null, 95.25)))
        db.unknownFrames.record(UnknownFrame(t0, GlassesModel.G2, 1, null, null, byteArrayOf(1, 2)))
        val dump = StringBuilder().also { db.dump(it) }.toString()
        assertTrue("unknown_frame" !in dump, dump)

        JvmDatabase.open(null, EmptyCoroutineContext).use { other ->
            other.suggestions.learn("left over", t0)
            other.restore(dump)
            val summary = other.history.sessions(10).first().single()
            assertEquals("it's; a\n'title'", summary.title)
            assertEquals(listOf("Weather"), other.suggestions.top(10).first().map { it.text })
            assertEquals(95.25, other.health.records(HealthMetric.SpO2, t0, t0 + 1.hours).first().single().min)
            assertEquals(s + 1, other.history.startSession("pipeline", t0), "ids continue after the restored ones")
        }
    }

    @Test
    fun aDumpExportedBeforeTheRenameStillRestores() = runTest {
        val dump = StringBuilder().also { db.dump(it) }.toString()
        val legacy = DatabaseDump.LEGACY_HEADER + dump.substring(dump.indexOf('\n'))
        db.suggestions.learn("Weather", t0)
        db.restore(legacy)
        assertTrue(db.suggestions.top(10).first().isEmpty())
    }

    @Test
    fun aDoctoredDumpIsRefusedWhole() = runTest {
        db.suggestions.learn("kept", t0)
        val header = "-- DotLens database dump\n-- schema_version ${AppDatabase.SCHEMA_VERSION}\n"
        val attacks = listOf(
            "INSERT INTO suggestion(text,created_at_ms) VALUES('a',1);\nDROP TABLE ai_turn;\n",
            "ATTACH DATABASE '/tmp/x' AS x;\n",
            "INSERT INTO suggestion(text,created_at_ms) VALUES((SELECT 1),1);\n",
            "INSERT INTO sqlite_master(name) VALUES('x');\n",
            "INSERT INTO suggestion(text,created_at_ms) VALUES('unterminated,1);\n",
        )
        for (attack in attacks) assertFailsWith<DumpException>(attack) { db.restore(header + attack) }
        assertFailsWith<DumpException> { db.restore("-- DotLens database dump\n-- schema_version 99\n") }
        assertFailsWith<DumpException> { db.restore("hello") }
        assertEquals(listOf("kept"), db.suggestions.top(10).first().map { it.text })
    }

    @Test
    fun aDatabaseFromANewerAppIsNotOpened() {
        val file = dir.resolve(JvmDatabase.FILE_NAME)
        JdbcSqliteDriver("jdbc:sqlite:$file").use { it.execute(null, "PRAGMA user_version = 99", 0) }
        val e = assertFailsWith<DatabaseTooNewException> { JvmDatabase.open(file, EmptyCoroutineContext) }
        assertEquals(99L, e.version)
    }

    @Test
    fun aFileDatabaseKeepsItsRowsAcrossOpens() = runTest {
        val file = dir.resolve("sub").resolve(JvmDatabase.FILE_NAME)
        JvmDatabase.open(file, EmptyCoroutineContext).use { it.suggestions.learn("persisted", t0) }
        JvmDatabase.open(file, EmptyCoroutineContext).use { assertEquals("persisted", it.suggestions.top(1).first().single().text) }
    }

    @Test
    fun aSchemaOneDatabaseIsMigratedAndKeepsItsRows() = runTest {
        val file = dir.resolve(JvmDatabase.FILE_NAME)
        val schema1 = javaClass.getResource("/schema1.sql")!!.readText()
        JdbcSqliteDriver("jdbc:sqlite:$file").use { driver ->
            DatabaseDump.split(schema1).forEach { driver.execute(null, it, 0) }
            driver.execute(null, "INSERT INTO ai_session(backend, title, started_at_ms) VALUES ('pipeline', 'kept', 0)", 0)
        }
        JvmDatabase.open(file, EmptyCoroutineContext).use { db ->
            assertEquals(AppDatabase.SCHEMA_VERSION, AppDatabase.userVersion(db.driver))
            assertEquals("kept", db.history.session(1)!!.title)
            val tables = names(db, "table")
            assertTrue(tables.containsAll(listOf("conversate_session", "cue", "kb_doc", "kb_chunk", "note", "quicklist", "script", "note_outbox", "note_pin")), "$tables")
            assertTrue("ai_turn_turn" in names(db, "index"))
        }
        // The migration and a fresh schema agree.
        JvmDatabase.open(dir.resolve("fresh.db"), EmptyCoroutineContext).use { fresh ->
            JvmDatabase.open(file, EmptyCoroutineContext).use { migrated ->
                assertEquals(columns(fresh), columns(migrated))
            }
        }
    }

    @Test
    fun theDatabaseFileAndItsDirectoryAreOwnerOnly() {
        val file = dir.resolve("private").resolve(JvmDatabase.FILE_NAME)
        JvmDatabase.open(file, EmptyCoroutineContext).close()
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.parent)))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
    }

    private fun names(db: AppDatabase, type: String): Set<String> =
        db.driver.executeQuery(null, "SELECT name FROM sqlite_master WHERE type = '$type'", { c ->
            val out = mutableSetOf<String>()
            while (c.next().value) out += c.getString(0)!!
            QueryResult.Value(out)
        }, 0).value

    private fun columns(db: AppDatabase): Map<String, List<String>> = names(db, "table").filterNot { it.startsWith("sqlite_") }.associateWith { t ->
        db.driver.executeQuery(null, "PRAGMA table_info($t)", { c ->
            val out = mutableListOf<String>()
            while (c.next().value) out += "${c.getString(1)} ${c.getString(2)} ${c.getLong(3)} ${c.getString(4)}"
            QueryResult.Value(out)
        }, 0).value
    }
}
