package net.prototux.nothingeven.core.data.notes

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.db.JvmDatabase
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class NoteAndQuickListRepositoryTest {
    private val db = JvmDatabase.open(null, EmptyCoroutineContext)
    private val t0 = Instant.parse("2026-11-22T10:00:00Z")

    @AfterTest
    fun close() = db.close()

    @Test
    fun notesListPinnedFirstThenNewest() = runTest {
        db.notes.add("old", "a", pinned = false, at = t0)
        db.notes.add("pinned", "b", pinned = true, at = t0)
        db.notes.add("new", "c", pinned = false, at = t0 + 5.minutes)
        assertEquals(listOf("pinned", "new", "old"), db.notes.all().map { it.title })
    }

    @Test
    fun anUpdateOfAStaleRevisionChangesNothing() = runTest {
        val n = db.notes.add("t", "body", pinned = false, at = t0)
        val first = assertIs<RowWrite.Done<StoredNote>>(db.notes.update(n.id, n.revision, "t", "edited", pinned = true, at = t0 + 1.minutes))
        assertEquals(n.revision + 1, first.row.revision)
        val stale = assertIs<RowWrite.Stale<StoredNote>>(db.notes.update(n.id, n.revision, "t", "mine", pinned = false, at = t0))
        assertEquals("edited", stale.current?.body)
        assertIs<RowWrite.Stale<StoredNote>>(db.notes.delete(n.id, n.revision))
        assertIs<RowWrite.Done<StoredNote>>(db.notes.delete(n.id, first.row.revision))
        assertNull(db.notes.byId(n.id))
    }

    @Test
    fun quickListTasksTickWithRevisions() = runTest {
        val task = db.quickList.add("milk", t0)
        val done = assertIs<RowWrite.Done<*>>(db.quickList.update(task.id, task.revision, "milk", done = true, at = t0))
        assertEquals(true, db.quickList.all().single().done)
        assertIs<RowWrite.Stale<*>>(db.quickList.update(task.id, task.revision, "milk", done = false, at = t0))
        assertEquals(done.row, db.quickList.all().single())
    }
}
