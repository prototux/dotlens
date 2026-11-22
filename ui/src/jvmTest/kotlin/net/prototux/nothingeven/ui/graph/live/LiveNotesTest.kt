package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.db.AppDatabase
import net.prototux.nothingeven.core.data.db.JvmDatabase
import net.prototux.nothingeven.core.features.notes.UnsyncedNotes
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.notes.Note
import net.prototux.nothingeven.core.providers.notes.NoteWrite
import net.prototux.nothingeven.core.providers.notes.NotesBackend
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.apps.notes.NotesModel
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.ConflictChoice
import net.prototux.nothingeven.ui.graph.NativeApps
import net.prototux.nothingeven.ui.graph.NoteDraft
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.NotesBackend as NotesBackendApi
import net.prototux.nothingeven.ui.model.NotesBackendId
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

class LiveNotesTest {
    private val db: AppDatabase = JvmDatabase.open(null, EmptyCoroutineContext)
    private val server = ServerNotes()

    @AfterTest
    fun close() = db.close()

    private fun TestScope.notes(backend: NotesBackend? = server) = LiveNotes(
        backend = { backend },
        queue = UnsyncedNotes(db.noteOutbox, { backend }),
        buildProblem = MutableStateFlow(null),
        backends = setOf(NotesBackendId.CalDavJournal),
        scope = backgroundScope,
    )

    @Test
    fun theListIsPinnedFirstThenNewest() = runTest {
        server.put(Note("a", "Old", "x", pinned = false, Instant.fromEpochSeconds(1), "1"))
        server.put(Note("b", "New", "y", pinned = false, Instant.fromEpochSeconds(3), "1"))
        server.put(Note("c", "Pinned", "z", pinned = true, Instant.fromEpochSeconds(2), "1"))
        val notes = notes()
        assertIs<Outcome.Ok>(notes.refresh())
        runCurrent()
        assertEquals(listOf("Pinned", "New", "Old"), notes.notes.value.map { it.title })
    }

    @Test
    fun aNewNoteTheBackEndRefusesWaitsUnderNotSyncedUntilItIsSentAgain() = runTest {
        val notes = notes()
        server.refuse = true
        assertIs<Outcome.Ok>(notes.save(NoteDraft(null, "Groceries", "milk")), "kept on this device counts as saved")
        runCurrent()
        val kept = notes.unsynced.value.single()
        assertEquals("Groceries", kept.title)

        server.refuse = false
        assertIs<Outcome.Ok>(notes.sendAgain(kept.id))
        runCurrent()
        assertEquals(emptyList(), notes.unsynced.value)
        assertEquals(listOf("milk"), server.all().map { it.body })
    }

    @Test
    fun aRefusedNewNoteClosesTheEditorSoASecondSaveCannotQueueACopy() = runTest {
        val live = notes()
        val graph = object : AppGraph by FakeGraph() {
            override val apps: NativeApps = object : NativeApps {
                override val notes: NotesBackendApi = live
            }
        }
        val model = NotesModel(graph, backgroundScope)
        server.refuse = true
        model.newNote()
        model.saveNote(NoteDraft(null, "Groceries", "milk"))
        runCurrent()
        assertNull(model.state.value.editor, "the editor closed: the note is kept under Not synced")
        assertIs<Outcome.Ok>(model.state.value.actions.last?.outcome)
        assertEquals(listOf("Groceries"), live.unsynced.value.map { it.title })
    }

    @Test
    fun anEditOverANewerCopyIsAConflictTheUserSettles() = runTest {
        server.put(Note("a", "Plan", "v1", pinned = false, Instant.fromEpochSeconds(1), "1"))
        val notes = notes()
        notes.refresh()
        server.put(Note("a", "Plan", "theirs", pinned = false, Instant.fromEpochSeconds(2), "2"))

        assertIs<Outcome.Failed>(notes.save(NoteDraft("a", "Plan", "mine")))
        runCurrent()
        val conflict = notes.conflicts.value.single()
        assertEquals("mine", conflict.mine)
        assertEquals("theirs", conflict.theirs)

        assertIs<Outcome.Ok>(notes.resolve(conflict.id, ConflictChoice.KeepMine))
        runCurrent()
        assertEquals(emptyList(), notes.conflicts.value)
        assertEquals(listOf("mine"), server.all().map { it.body })
    }

    @Test
    fun withoutABackEndEveryActionSaysSo() = runTest {
        val notes = notes(backend = null)
        assertIs<Outcome.Failed>(notes.refresh())
        assertIs<Outcome.Failed>(notes.save(NoteDraft(null, "x", "y")))
        runCurrent()
        assertNotNull(notes.problem.value)
    }

    /** A server that checks versions like CalDAV's ETags and can refuse every write. */
    private class ServerNotes : NotesBackend {
        override val name = "server"
        var refuse = false
        private val notes = linkedMapOf<String, Note>()
        private var next = 100

        fun put(n: Note) {
            notes[n.id] = n
        }

        fun all() = notes.values.toList()

        override suspend fun list(): ProviderResult<List<Note>> = ProviderResult.Ok(all())

        override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite {
            if (refuse) return NoteWrite.Failed(ProviderError.Network("offline"))
            val n = Note("n${next++}", title, body, pinned, Instant.fromEpochSeconds(10), "1")
            put(n)
            return NoteWrite.Saved(n)
        }

        override suspend fun update(base: Note, title: String, body: String, pinned: Boolean): NoteWrite {
            if (refuse) return NoteWrite.Failed(ProviderError.Network("offline"))
            val current = notes[base.id]
            if (current?.version != base.version) return NoteWrite.Conflict(current)
            val n = base.copy(title = title, body = body, pinned = pinned, version = "${base.version}+")
            put(n)
            return NoteWrite.Saved(n)
        }

        override suspend fun delete(base: Note): NoteWrite {
            val current = notes[base.id] ?: return NoteWrite.Conflict(null)
            if (current.version != base.version) return NoteWrite.Conflict(current)
            notes.remove(base.id)
            return NoteWrite.Saved(base)
        }
    }
}
