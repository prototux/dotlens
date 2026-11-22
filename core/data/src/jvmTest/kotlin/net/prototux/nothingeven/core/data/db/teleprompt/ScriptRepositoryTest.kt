package net.prototux.nothingeven.core.data.db.teleprompt

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.db.JvmDatabase
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class ScriptRepositoryTest {
    private val db = JvmDatabase.open(null, EmptyCoroutineContext)
    private val scripts = db.scripts
    private val t0 = Instant.parse("2026-11-22T10:00:00Z")

    @AfterTest
    fun cleanUp() = db.close()

    @Test
    fun scriptsAreListedByLastUseOrEdit() = runTest {
        val a = scripts.add("Keynote", "Hello all.", t0)
        val b = scripts.add("  ", "Toast.", t0 + 1.minutes)
        assertEquals(listOf(b, a), scripts.recentOnce(10).map { it.id })
        assertEquals("Script", scripts.byId(b)?.title)

        scripts.used(a, t0 + 5.minutes)
        assertEquals(listOf(a, b), scripts.recent(10).first().map { it.id })
        assertEquals(t0 + 5.minutes, scripts.byId(a)?.lastUsed)

        scripts.update(b, "Wedding toast", "To the couple.", t0 + 10.minutes)
        assertEquals(listOf(b, a), scripts.recentOnce(10).map { it.id })
        assertEquals("To the couple.", scripts.byId(b)?.body)
        assertEquals(listOf(b), scripts.recentOnce(1).map { it.id })

        scripts.delete(a)
        assertNull(scripts.byId(a))
    }

    @Test
    fun filesAreImportedAndOthersRefused() = runTest {
        val id = scripts.import("talks/intro.md", "# Intro\n\nHello **world**.".encodeToByteArray(), t0).getOrThrow()
        val s = scripts.byId(id)!!
        assertEquals("Intro", s.title)
        assertEquals("Intro\n\nHello world.", s.body)
        assertEquals("intro.md", s.sourceName)

        val refused = scripts.import("slides.pdf", ByteArray(3), t0)
        assertTrue(refused.isFailure)
        assertEquals(1, scripts.recentOnce(10).size)
    }

    @Test
    fun scriptsTravelInTheConfigBundleDump() = runTest {
        scripts.add("Keynote", "It's a 'quoted' line.", t0)
        val dump = StringBuilder().also { db.dump(it) }.toString()
        assertTrue("INSERT INTO script(" in dump)
        val other = JvmDatabase.open(null, EmptyCoroutineContext)
        other.restore(dump)
        assertEquals("It's a 'quoted' line.", other.scripts.recentOnce(1).single().body)
        other.close()
    }
}
