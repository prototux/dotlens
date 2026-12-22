package net.prototux.dotlens.core.features.notes

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.audio.AudioException
import net.prototux.dotlens.core.device.audio.AudioIn
import net.prototux.dotlens.core.device.audio.Pcm16k
import net.prototux.dotlens.core.device.notes.DraftAction
import net.prototux.dotlens.core.device.notes.NoteListDirection
import net.prototux.dotlens.core.device.notes.NoteRequest
import net.prototux.dotlens.core.device.notes.VoiceAction
import net.prototux.dotlens.core.features.evenai.FakeMic
import net.prototux.dotlens.core.features.evenai.FakeStt
import net.prototux.dotlens.core.features.evenai.LocalTime
import net.prototux.dotlens.core.providers.notes.NotesBackend
import net.prototux.dotlens.core.providers.stt.SttOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class NotesSessionTest {
    private val layout = NoteLayout(LocalTime { Duration.ZERO }) { Instant.fromEpochSeconds(1_800_000_000L + 3_600) }
    private val logs = mutableListOf<String>()

    private fun TestScope.session(port: FakeNotePort, backend: NotesBackend, stt: FakeStt? = FakeStt(), local: NotesBackend? = null) =
        NotesSession(port, backend, layout, stt?.let { Dictation(it, SttOptions()) }, FakeMic(quiet = 0), backgroundScope, { logs += it }, local) {}

    private suspend fun TestScope.dictate(s: NotesSession) {
        s.handle(NoteRequest.Voice(VoiceAction.Start))
        testScheduler.advanceTimeBy(2.5.seconds)
        s.handle(NoteRequest.Voice(VoiceAction.StopManual))
        testScheduler.runCurrent()
    }

    @Test
    fun aDraftNothingTookIsKeptForAnotherSave() = runTest {
        val port = FakeNotePort()
        val backend = FlakyNotes()
        val s = session(port, backend)
        dictate(s)
        s.handle(NoteRequest.Draft(DraftAction.Save))
        assertEquals(listOf(true), port.offline, "the glasses hear the save failed")
        assertTrue(backend.store.notes.isEmpty())

        backend.down = false
        s.handle(NoteRequest.Draft(DraftAction.Save))
        assertEquals("What time is it?", backend.store.notes.single().body)
    }

    @Test
    fun aDraftTheBackEndRefusesOrThrowsOnIsKeptInTheLocalNotes() = runTest {
        val local = MemoryNotes()
        val s = session(FakeNotePort(), FlakyNotes(throws = true), local = local)
        dictate(s)
        s.handle(NoteRequest.Draft(DraftAction.Save))
        assertEquals("What time is it?", local.notes.single().body)
        assertTrue(logs.any { "not synced" in it })
    }

    @Test
    fun aDraftStillOpenWhenTheSessionEndsIsFiledAsANote() = runTest {
        val backend = MemoryNotes()
        val s = session(FakeNotePort(), backend)
        dictate(s)
        s.rescue()
        assertEquals("What time is it?", backend.notes.single().body)
        s.rescue()
        assertEquals(1, backend.notes.size, "nothing left to file")
    }

    @Test
    fun aFailingMicrophoneEndsTheDictationButNotTheSession() = runTest {
        val backend = MemoryNotes()
        val broken = object : AudioIn {
            override val name = "busy"
            override fun capture(): Flow<Pcm16k> = flow { throw AudioException("in use by another app") }
        }
        val s = NotesSession(FakeNotePort(), backend, layout, Dictation(FakeStt(), SttOptions()), broken, backgroundScope, { logs += it }, null) {}
        s.handle(NoteRequest.Voice(VoiceAction.Start))
        testScheduler.runCurrent()
        assertTrue(logs.any { "microphone failed" in it }, "$logs")
        s.handle(NoteRequest.ListPage(1, NoteListDirection.First, null))
    }

    @Test
    fun theListComesInBatchesPinnedFirstThenNewest() = runTest {
        val port = FakeNotePort()
        val s = session(port, MemoryNotes(*Array(12) { note(it, pinned = it == 2) }))
        s.handle(NoteRequest.Opened(background = false))
        s.handle(NoteRequest.ListPage(1, NoteListDirection.First, null))
        val first = port.lists.single()
        assertEquals(NotesSession.BATCH, first.notes.size)
        assertTrue(first.more)
        assertEquals(listOf("Note 2", "Note 11", "Note 10"), first.notes.take(3).map { it.title })
        assertTrue(first.notes[0].pinned)

        s.handle(NoteRequest.ListPage(2, NoteListDirection.Down, first.notes.last().id))
        val rest = port.lists.last()
        assertEquals(listOf("Note 1", "Note 0"), rest.notes.map { it.title })
        assertFalse(rest.more)

        s.handle(NoteRequest.ListPage(3, NoteListDirection.Up, rest.notes.first().id))
        assertEquals(first.notes.takeLast(NotesSession.BATCH).map { it.id }, port.lists.last().notes.map { it.id })
    }

    @Test
    fun aNoteIsServedAsMetaThenPagesAndAMissingOneIsSaidToBeGone() = runTest {
        val port = FakeNotePort()
        val body = (1..20).joinToString("\n") { "line $it" }
        val s = session(port, MemoryNotes(note(0, body = body)))
        s.handle(NoteRequest.ListPage(1, NoteListDirection.First, null))
        val id = port.lists.single().notes.single().id
        s.handle(NoteRequest.Detail(2, id))
        val d = port.details.single()!!
        assertEquals(20, d.lines)
        assertEquals(4, d.pages)
        s.handle(NoteRequest.Page(3, id, 3))
        assertEquals("line 19\nline 20", port.pages.single().text)
        assertEquals(18, port.pages.single().startLine)

        s.handle(NoteRequest.Page(4, id, 4))
        assertEquals(listOf(id), port.invalidated)
        s.handle(NoteRequest.Detail(5, "nope"))
        assertNull(port.details.last())
    }

    @Test
    fun aDictatedDraftStreamsEditsAndIsSavedAsANote() = runTest {
        val port = FakeNotePort()
        val backend = MemoryNotes()
        val s = session(port, backend)
        s.handle(NoteRequest.Draft(DraftAction.Create))
        s.handle(NoteRequest.Voice(VoiceAction.Start))
        testScheduler.advanceTimeBy(2.5.seconds)
        assertEquals(FakeNotePort.Drafted(0, "What", final = false), port.drafts.first())
        s.handle(NoteRequest.Voice(VoiceAction.StopManual))
        testScheduler.runCurrent()
        // "What" is kept; the rest is appended.
        assertEquals(FakeNotePort.Drafted(4, " time is it?", final = true), port.drafts.last())

        s.handle(NoteRequest.Draft(DraftAction.Save))
        assertEquals("What time is it?", backend.notes.single().body)
        assertEquals("What time is it?", backend.notes.single().title)
        assertEquals(1, port.refreshes)
    }

    @Test
    fun undoTakesBackTheLastDictation() = runTest {
        val port = FakeNotePort()
        val s = session(port, MemoryNotes())
        s.handle(NoteRequest.Voice(VoiceAction.Start))
        testScheduler.advanceTimeBy(1.seconds)
        s.handle(NoteRequest.Voice(VoiceAction.StopTimeout))
        testScheduler.runCurrent()
        s.handle(NoteRequest.Draft(DraftAction.Undo))
        assertEquals(FakeNotePort.Drafted(0, "", final = true), port.drafts.last())
        s.handle(NoteRequest.Draft(DraftAction.Save))
        assertTrue(logs.any { "empty draft" in it })
    }

    @Test
    fun withoutSpeechToTextTheGlassesAreToldTheServiceIsOff() = runTest {
        val port = FakeNotePort()
        session(port, MemoryNotes(), stt = null).handle(NoteRequest.Voice(VoiceAction.Start))
        assertEquals(listOf(true), port.offline)
    }

    @Test
    fun layoutWrapsLongWordsAndStampsByAge() {
        assertEquals(listOf("aaaaa", "aaa b", "cc"), NoteLayout.wrap("aaaaaaaa b cc", width = 5))
        assertEquals(listOf(""), NoteLayout.wrap(""))
        assertEquals(1, NoteLayout.pages(0))
        assertEquals("09:00", layout.stamp(Instant.fromEpochSeconds(1_800_000_000L + 3_600)))
        assertEquals("01-14", layout.stamp(Instant.fromEpochSeconds(1_800_000_000L - 86_400)))
        assertEquals("2026-01-15", layout.stamp(Instant.fromEpochSeconds(1_800_000_000L - 365 * 86_400)))
        assertEquals("Buy milk and eggs before noon…", NoteDraft.title("Buy milk and eggs before noon tomorrow please"))
    }
}
