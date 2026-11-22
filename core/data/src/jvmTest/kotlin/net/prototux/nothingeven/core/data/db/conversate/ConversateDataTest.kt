package net.prototux.nothingeven.core.data.db.conversate

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.db.AppDatabase
import net.prototux.nothingeven.core.data.db.JvmDatabase
import net.prototux.nothingeven.core.data.db.NeDatabase
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class ConversateDataTest {
    private val db = JvmDatabase.open(null, EmptyCoroutineContext)
    private val t0 = Instant.parse("2026-11-22T15:02:00Z")

    @AfterTest
    fun cleanUp() = db.close()

    private val pricing = """
        # Pricing

        The CXL pooling tier costs 40% less than dedicated memory.

        ## Discounts

        Marek can approve a discount up to 15% for a two-year contract.
    """.trimIndent()

    @Test
    fun aSessionKeepsItsCuesAndTheirDwellAndGoesWithThem() = runTest {
        val repo = db.conversate
        val id = repo.start(t0, "Vendor call", noteDocId = 3, decisionModel = "rules")
        repo.addCue(CueRecord(id, 1, "question", "Presenter", "Marek presents.", "a question was just asked", "rules", null, t0, t0 + 1.minutes))
        repo.setDwell(id, tagId = 1, dwellMs = 4200)
        repo.finish(id, t0 + 30.minutes, "Vendor call", "[00:01] who presents?", "Marek presents.", """{"topics":[]}""", """{"cues":1}""")
        val s = repo.session(id)!!
        assertEquals("Marek presents." to (t0 + 30.minutes), s.summary to s.endedAt)
        assertEquals(listOf(4200L), repo.cues(id).map { it.dwellMs })
        assertEquals(listOf(id), repo.recent(10).first().map { it.id })
        repo.delete(id)
        assertNull(repo.session(id))
        assertEquals(emptyList(), repo.cues(id))
    }

    @Test
    fun theKnowledgeBaseFindsChunksWithCitationsAndForgetsDeletedDocuments() = runTest {
        val kb = db.knowledge
        val doc = kb.add(KbKind.File, "Pricing notes", pricing, t0, source = "pricing.md")
        kb.add(KbKind.PrepNote, "Vendor call", "Ask who presents the Q3 plan.", t0)
        val hits = kb.search("can we get a discount on a two-year contract?", 3)
        val best = hits.first()
        assertEquals(doc, best.docId)
        assertEquals("Pricing notes › Discounts §2", best.citation)
        assertTrue("15%" in best.snippet, best.snippet)
        assertEquals(listOf("Vendor call"), kb.docs(KbKind.PrepNote).map { it.title })
        assertEquals(emptyList(), kb.search("discount", 3, kinds = setOf(KbKind.Session)))
        assertEquals(emptyList(), kb.search("the and of", 3), "stop words alone find nothing")

        kb.delete(doc)
        assertEquals(emptyList(), kb.search("discount contract", 3))
    }

    @Test
    fun reImportingAFileReplacesItsChunks() = runTest {
        val kb = db.knowledge
        val first = kb.upsert(KbKind.File, "pricing.md", "Pricing", "Old tariff: dedicated memory only.", t0)
        val second = kb.upsert(KbKind.File, "pricing.md", "Pricing", pricing, t0 + 1.minutes)
        assertEquals(first, second)
        assertEquals(emptyList(), kb.search("tariff", 3))
        assertEquals(first, kb.search("pooling tier", 3).single().docId)
        assertEquals(t0 + 1.minutes, kb.doc(first)!!.updatedAt)
    }

    @Test
    fun theIndexIsFts5OnTheDesktopAndRebuiltWhenMissing() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, java.util.Properties().apply { put("foreign_keys", "true") }, NeDatabase.Schema)
        val app = AppDatabase(driver, EmptyCoroutineContext)
        app.knowledge.add(KbKind.File, "Pricing notes", pricing, t0)
        val sql = driver.executeQuery(null, "SELECT sql FROM sqlite_master WHERE name = 'kb_chunk_fts'", { c ->
            QueryResult.Value(if (c.next().value) c.getString(0) else null)
        }, 0).value
        assertTrue(sql.orEmpty().contains("fts5", ignoreCase = true), sql)
        // A restored database has chunks but no index yet: the first search builds it from kb_chunk.
        driver.execute(null, "DROP TABLE kb_chunk_fts", 0)
        val fresh = AppDatabase(driver, EmptyCoroutineContext)
        assertEquals(1, fresh.knowledge.search("discount", 3).size)
        app.close()
    }

    @Test
    fun aRestoredKnowledgeBaseIsSearchable() = runTest {
        val source = JvmDatabase.open(null, EmptyCoroutineContext)
        source.knowledge.add(KbKind.File, "Pricing notes", pricing, t0)
        val dump = StringBuilder().also { source.dump(it) }.toString()
        source.close()
        JvmDatabase.open(null, EmptyCoroutineContext).use { other ->
            other.knowledge.add(KbKind.File, "Old", "nothing about it", t0)
            other.knowledge.search("anything", 1) // builds the index before the restore
            other.restore(dump)
            assertEquals(listOf("Pricing notes"), other.knowledge.search("discount", 3).map { it.title })
        }
    }
}
