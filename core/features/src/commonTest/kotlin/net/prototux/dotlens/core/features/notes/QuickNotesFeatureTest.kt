package net.prototux.dotlens.core.features.notes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.audio.Pcm16k
import net.prototux.dotlens.core.device.notes.QuickNote
import net.prototux.dotlens.core.device.notes.QuickNotePort
import net.prototux.dotlens.core.device.notes.Recording
import net.prototux.dotlens.core.features.FakeConfig
import net.prototux.dotlens.core.features.FakeDriver
import net.prototux.dotlens.core.features.FeatureHost
import net.prototux.dotlens.core.features.FeatureRegistry
import net.prototux.dotlens.core.link.MonotonicClock
import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.ProviderSet
import net.prototux.dotlens.core.providers.notes.Note
import net.prototux.dotlens.core.providers.notes.NoteWrite
import net.prototux.dotlens.core.providers.notes.NotesBackend
import net.prototux.dotlens.core.providers.stt.SttOptions
import net.prototux.dotlens.core.providers.stt.SttProvider
import net.prototux.dotlens.core.providers.stt.Transcript
import net.prototux.dotlens.core.providers.stt.Utterance

@OptIn(ExperimentalCoroutinesApi::class)
class QuickNotesFeatureTest {
    private class Glasses : QuickNotePort {
        override val slots = 4
        override val recordings = MutableSharedFlow<List<Recording>>(extraBufferCapacity = 4)
        val shown = HashMap<Int, QuickNote?>()
        val stored = mutableListOf<Recording>()

        override suspend fun show(slot: Int, note: QuickNote?) = PortResult.Ok.also { shown[slot] = note }
        override suspend fun list() = stored.toList()
        override suspend fun fetch(recording: Recording) = Pcm16k(ShortArray(1600))
        override suspend fun delete(recording: Recording) = PortResult.Ok.also { stored -= recording }
        override suspend fun startDictation() = PortResult.Ok
        override suspend fun dictated(text: String, final: Boolean) = PortResult.Ok
        override suspend fun stopDictation() = PortResult.Ok
    }

    private class Store : NotesBackend {
        override val name = "test"
        val notes = mutableListOf<Note>()
        override suspend fun list() = ProviderResult.Ok(notes.toList())
        override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite {
            val n = Note("${notes.size}", title, body, pinned, Instant.fromEpochSeconds(notes.size.toLong()), null)
            notes += n
            return NoteWrite.Saved(n)
        }
        override suspend fun update(base: Note, title: String, body: String, pinned: Boolean): NoteWrite = NoteWrite.Conflict(null)
        override suspend fun delete(base: Note): NoteWrite = NoteWrite.Conflict(null)
    }

    private class Ears(var answer: String?) : SttProvider {
        override suspend fun transcribe(utterance: Utterance, o: SttOptions): ProviderResult<Transcript> =
            answer?.let { ProviderResult.Ok(Transcript(it, final = true)) } ?: ProviderResult.Failed(ProviderError.Source("down"))
    }

    private fun TestScope.start(glasses: Glasses, deps: NotesDeps) {
        val notes = NotesFeature(deps)
        val driver = FakeDriver(mapOf(QuickNotePort to glasses))
        val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
        val host = FeatureHost(
            driver, FeatureRegistry(listOf(QuickNotesFeature(notes, deps))), ProviderSet.Empty, FakeConfig(), clock = clock, timeSource = testScheduler.timeSource,
        )
        driver.ready()
        backgroundScope.launch { host.run() }
    }

    @Test
    fun aRecordingLeavesTheGlassesOnlyOnceItsTextIsSaved() = runTest {
        val glasses = Glasses().apply { stored += Recording(1, 42, Instant.fromEpochSeconds(5)) }
        val store = Store()
        val ears = Ears(null)
        start(glasses, NotesDeps({ store }, stt = { ears }))
        delay(10.seconds)
        assertEquals(1, glasses.stored.size, "speech to text is down: the recording stays")
        ears.answer = "Call the plumber"
        delay(11.minutes)
        assertEquals("Call the plumber", store.notes.single().body)
        assertTrue(glasses.stored.isEmpty())
        assertEquals("Call the plumber", glasses.shown[0]?.body, "the new note is on the dashboard")
    }

    @Test
    fun theDashboardShowsPinnedNotesFirstAndEmptiesTheRest() = runTest {
        val glasses = Glasses()
        val store = Store().apply { create("old", "1", pinned = true); create("mid", "2", false); create("new", "3", false) }
        start(glasses, NotesDeps({ store }))
        delay(1.seconds)
        assertEquals(listOf("old", "new", "mid", null), (0..3).map { glasses.shown[it]?.title })
        assertTrue(3 in glasses.shown, "what another app left there is cleared")
    }
}
