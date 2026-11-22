package net.prototux.nothingeven.core.data.notes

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

class NoteOutboxTest {
    private val db = JvmDatabase.open(null, EmptyCoroutineContext)
    private val t0 = Instant.parse("2026-11-22T10:00:00Z")

    @AfterTest
    fun close() = db.close()

    @Test
    fun aKeptNoteIsOnThisDeviceAndListedAsNotSynced() = runTest {
        val e = db.noteOutbox.keep("Gate code", "4711", pinned = false, meantFor = "CalDAV https://dav.example", reason = "offline", at = t0)
        assertEquals("Gate code", e.note.title)
        assertEquals(0, e.attempts)
        assertNull(e.lastAttempt)
        assertEquals(listOf(e.note), db.notes.all(), "the text is in the notes table")
        assertEquals(listOf(e), db.noteOutbox.all())
    }

    @Test
    fun attemptsConflictsAndTheWaysOut() = runTest {
        val a = db.noteOutbox.keep("a", "1", false, "x", "offline", t0)
        val b = db.noteOutbox.keep("b", "2", false, "x", "offline", t0 + 1.minutes)
        val c = db.noteOutbox.keep("c", "3", false, "x", "offline", t0 + 2.minutes)
        db.noteOutbox.failed(a.note.id, "HTTP 503", t0 + 3.minutes)
        db.noteOutbox.conflict(b.note.id, TheirCopy("/j/b.ics", "b", "other"), "another note of that title", t0 + 3.minutes)
        val all = db.noteOutbox.all()
        assertEquals(listOf("HTTP 503", "another note of that title", "offline"), all.map { it.reason })
        assertEquals(listOf(1, 1, 0), all.map { it.attempts })
        assertEquals(TheirCopy("/j/b.ics", "b", "other"), all[1].conflict)
        assertEquals(t0 + 3.minutes, all[0].lastAttempt)

        db.noteOutbox.sent(a.note.id)
        db.noteOutbox.release(c.note.id)
        assertEquals(listOf(b.note.id), db.noteOutbox.all().map { it.note.id })
        assertEquals(listOf("c", "b"), db.notes.all().map { it.title }, "a sent note leaves this device, a released one stays")
    }

    @Test
    fun anEntryWhoseNoteWasDeletedElsewhereGoesAway() = runTest {
        val e = db.noteOutbox.keep("a", "1", false, "x", "offline", t0)
        db.notes.delete(e.note.id, e.note.revision)
        assertTrue(db.noteOutbox.all().isEmpty())
    }

    @Test
    fun appSidePinsArePerScope() = runTest {
        db.notePins.set("folder-a", "x.md", true)
        db.notePins.set("folder-a", "x.md", true)
        db.notePins.set("folder-b", "y.md", true)
        assertEquals(setOf("x.md"), db.notePins.pinned("folder-a"))
        db.notePins.set("folder-a", "x.md", false)
        assertTrue(db.notePins.pinned("folder-a").isEmpty())
        assertEquals(setOf("y.md"), db.notePins.pinned("folder-b"))
    }
}
