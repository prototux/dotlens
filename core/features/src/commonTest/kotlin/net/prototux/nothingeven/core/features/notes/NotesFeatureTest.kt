package net.prototux.nothingeven.core.features.notes

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.notes.NoteListDirection
import net.prototux.nothingeven.core.device.notes.NotePort
import net.prototux.nothingeven.core.device.notes.NoteRequest
import net.prototux.nothingeven.core.features.Harness
import net.prototux.nothingeven.core.providers.notes.NoteWrite
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class NotesFeatureTest {
    @Test
    fun aPhoneEditThatMeetsANewerCopyIsShownAsAConflictUntilTheUserDecides() = runTest {
        val backend = MemoryNotes(note(1))
        val feature = NotesFeature(NotesDeps({ backend }))
        val read = backend.notes.single()
        backend.update(read, read.title, "changed on the laptop", pinned = false)

        assertIs<NoteWrite.Conflict>(feature.pin(read, pinned = true))
        val c = feature.conflicts.value.single()
        assertTrue(c.mine.pinned)
        assertEquals("changed on the laptop", c.theirs?.body)
        assertEquals("changed on the laptop", backend.notes.single().body, "nothing was merged or overwritten")

        val kept = assertIs<NoteWrite.Saved>(feature.resolve(c, keepMine = true))
        assertTrue(kept.note.pinned)
        assertEquals("body 1", kept.note.body)
        assertTrue(feature.conflicts.value.isEmpty())
    }

    @Test
    fun aSavedNoteRefreshesTheGlassesNotesApp() = runTest {
        val backend = MemoryNotes(note(1))
        val port = FakeNotePort()
        val feature = NotesFeature(NotesDeps({ backend }))
        val h = Harness(this, mapOf(NotePort to port), feature)
        h.start()
        h.ready()
        port.requests.emit(NoteRequest.ListPage(1, NoteListDirection.First, null))
        testScheduler.runCurrent()
        assertEquals(1, port.lists.single().notes.size)

        assertIs<NoteWrite.Saved>(feature.save("Transcript", "hello"))
        testScheduler.runCurrent()
        assertEquals(1, port.refreshes)
        assertEquals(2, feature.notes.value.size)
    }

    @Test
    fun aNoteTheBackEndRefusesIsKeptOnThisDevice() = runTest {
        val local = MemoryNotes()
        val logs = mutableListOf<String>()
        val throwing = NotesFeature(NotesDeps({ FlakyNotes(throws = true) }, local = local, log = { logs += it }))
        assertIs<NoteWrite.Saved>(throwing.save("Transcript", "hello"))
        val none = NotesFeature(NotesDeps({ null }, local = local))
        assertIs<NoteWrite.Saved>(none.save("Transcript 2", "again"))
        assertEquals(listOf("hello", "again"), local.notes.map { it.body })
        assertTrue(logs.single().contains("not synced"))

        assertIs<NoteWrite.Failed>(NotesFeature(NotesDeps({ FlakyNotes() })).save("Lost", "nowhere to go"))
    }
}
