package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.apps.notes.NotesModel
import net.prototux.nothingeven.ui.graph.ConflictChoice
import net.prototux.nothingeven.ui.graph.NoteConflict
import net.prototux.nothingeven.ui.graph.NoteDraft
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.UnsyncedChoice
import net.prototux.nothingeven.ui.graph.UnsyncedNote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D40's "Not synced" list, the conflict view and the note editor. */
@OptIn(ExperimentalCoroutinesApi::class)
class NotesSyncModelTest {
    private fun unsynced(id: String, theirs: String? = null) = UnsyncedNote(id, "Note $id", "mine $id", null, "CalDAV: 503", 2, theirs)

    @Test
    fun theNotSyncedListIsShownAndSendAgainTakesANoteOff() = runTest {
        val graph = FakeGraph()
        graph.apps.notes.unsynced.value = listOf(unsynced("1"), unsynced("2"))
        val model = NotesModel(graph, backgroundScope)
        runCurrent()
        assertEquals(listOf("1", "2"), model.state.value.unsynced.map { it.id })

        model.sendAgain("1")
        runCurrent()
        assertEquals(listOf("2"), model.state.value.unsynced.map { it.id })
    }

    @Test
    fun sendAllStopsAtTheFirstRefusalAndLeavesConflictsForTheUser() = runTest {
        val graph = FakeGraph()
        val notes = graph.apps.notes
        notes.unsynced.value = listOf(unsynced("1"), unsynced("2", theirs = "their text"), unsynced("3"), unsynced("4"))
        notes.sendAnswers["3"] = Outcome.Failed("still offline")
        val model = NotesModel(graph, backgroundScope)
        runCurrent()
        model.sendAllAgain()
        runCurrent()
        assertEquals(listOf("send 1", "send 3"), notes.calls)
        assertEquals(Outcome.Failed("still offline"), model.state.value.actions.last?.outcome)
        assertEquals(listOf("2", "3", "4"), model.state.value.unsynced.map { it.id })
    }

    @Test
    fun anUnsyncedConflictIsSettledOnlyByTheUsersChoice() = runTest {
        val graph = FakeGraph()
        graph.apps.notes.unsynced.value = listOf(unsynced("2", theirs = "their text"))
        val model = NotesModel(graph, backgroundScope)
        runCurrent()
        model.choose("2", UnsyncedChoice.KeepOnDevice)
        runCurrent()
        assertEquals(listOf("choose 2 KeepOnDevice"), graph.apps.notes.calls)
        assertTrue(model.state.value.unsynced.isEmpty())
    }

    @Test
    fun aConflictOpensInFullAndClosesOnceSettled() = runTest {
        val graph = FakeGraph()
        graph.apps.notes.conflicts.value = listOf(NoteConflict("c1", "Plan", "mine", "theirs", null, null))
        val model = NotesModel(graph, backgroundScope)
        model.showConflict("c1")
        runCurrent()
        assertEquals("c1", model.state.value.openConflict)
        model.resolve("c1", ConflictChoice.KeepBoth)
        runCurrent()
        assertNull(model.state.value.openConflict)
    }

    @Test
    fun theEditorWritesANewNoteAndRefusesAnEmptyOne() = runTest {
        val graph = FakeGraph()
        val model = NotesModel(graph, backgroundScope)
        model.newNote()
        runCurrent()
        assertEquals(NoteDraft(null, "", ""), model.state.value.editor)

        model.saveNote(NoteDraft(null, " ", ""))
        runCurrent()
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)
        assertTrue(graph.apps.notes.stored.isEmpty())

        model.saveNote(NoteDraft(null, " Groceries ", "- milk", pinned = true))
        runCurrent()
        assertEquals(NoteDraft("n1", "Groceries", "- milk", pinned = true), graph.apps.notes.stored["n1"])
        assertNull(model.state.value.editor, "closed once saved")
    }

    @Test
    fun openingANoteLoadsItAndDeletingItClosesTheEditor() = runTest {
        val graph = FakeGraph()
        graph.apps.notes.stored["n7"] = NoteDraft("n7", "Ideas", "text")
        val model = NotesModel(graph, backgroundScope)
        model.openNote("n7")
        runCurrent()
        assertEquals("Ideas", model.state.value.editor?.title)
        model.deleteNote("n7")
        runCurrent()
        assertNull(model.state.value.editor)
        assertTrue("n7" !in graph.apps.notes.stored)
    }
}
