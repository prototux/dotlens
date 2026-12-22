package net.prototux.dotlens.core.features.transcribe

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.Port
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.TranscribePort
import net.prototux.dotlens.core.device.TranscribeRequest
import net.prototux.dotlens.core.features.Harness
import net.prototux.dotlens.core.features.evenai.FakeMic
import net.prototux.dotlens.core.features.notes.FlakyNotes
import net.prototux.dotlens.core.features.notes.MemoryNotes
import net.prototux.dotlens.core.features.notes.NotesDeps
import net.prototux.dotlens.core.features.notes.NotesFeature
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class TranscribeFeatureTest {
    private val port = FakeTranscribePort()
    private val stt = ScriptedStt("What time is it?")
    private val notes = FakeNotes.saving()

    private fun TestScope.started(saveToNotes: Boolean = true): Pair<Harness, TranscribeFeature> {
        val feature = TranscribeFeature(TranscribeDeps(audioIn = FakeMic(endless = false), stt = { stt }, notes = notes))
        val h = Harness(this, mapOf<PortKey<*>, Port>(TranscribePort to port), feature)
        h.config[TranscribeFeature.ID] = mapOf(TranscribeFeature.SAVE_TO_NOTES to SettingValue.Flag(saveToNotes))
        h.start()
        h.ready()
        return h to feature
    }

    private suspend fun TestScope.glasses(r: TranscribeRequest) {
        port.requests.emit(r)
        runCurrent()
    }

    @Test
    fun captionsGoToTheGlassesAndTheTranscriptToNotesWhenTheAppCloses() = runTest {
        val (_, feature) = started()
        glasses(TranscribeRequest.Opened)
        advanceTimeBy(5.seconds)
        assertEquals(1, port.opens)
        assertEquals(listOf("What" to false, "What time is it?" to true), port.captions)
        assertEquals(TranscribeSession(listOf("What time is it?"), null, onGlasses = true), feature.session.value)

        glasses(TranscribeRequest.Closed)
        assertEquals(listOf("Transcript 2026-11-22 08:00" to "What time is it?"), notes.saved)
        assertNull(feature.session.value)
        assertEquals(0, port.closes)
    }

    @Test
    fun firmwareWithoutTranscribeKeepsTheSessionOnThePhone() = runTest {
        port.openAnswer = PortResult.Rejected(null, "no reply from the glasses")
        val (h, feature) = started()
        assertTrue(feature.start())
        runCurrent()
        advanceTimeBy(5.seconds)
        assertEquals(emptyList(), port.captions)
        assertEquals(TranscribeSession(listOf("What time is it?"), null, onGlasses = false), feature.session.value)
        assertTrue(h.logs.any { "captions stay on the phone" in it })
        assertTrue(feature.stop())
        runCurrent()
        assertEquals(0, port.closes)
        assertEquals(1, notes.saved.size)
    }

    @Test
    fun nothingIsSavedWhenTheSettingIsOffOrNothingWasSaid() = runTest {
        val (_, feature) = started(saveToNotes = false)
        glasses(TranscribeRequest.Opened)
        advanceTimeBy(5.seconds)
        glasses(TranscribeRequest.Closed)
        assertEquals(emptyList(), notes.saved)

        stt.fail = true
        glasses(TranscribeRequest.Opened)
        advanceTimeBy(5.seconds)
        assertTrue(feature.stop())
        runCurrent()
        assertEquals(1, port.closes)
        assertEquals(emptyList(), notes.saved)
    }

    @Test
    fun aDroppedLinkStillSavesTheTranscript() = runTest {
        val (h, _) = started()
        glasses(TranscribeRequest.Opened)
        advanceTimeBy(5.seconds)
        h.reconnect()
        assertEquals(1, notes.saved.size)
    }

    @Test
    fun aLinkLostDuringTheCloseStillSavesTheTranscriptOnce() = runTest {
        val (h, feature) = started()
        glasses(TranscribeRequest.Opened)
        advanceTimeBy(5.seconds)
        val gate = CompletableDeferred<Unit>()
        port.closeGate = gate
        assertTrue(feature.stop())
        runCurrent()
        h.driver.links(LinkState.Ready, LinkState.Recovering)
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("What time is it?"), notes.saved.map { it.second })
    }

    @Test
    fun aFailingNotesBackEndIsLogged() = runTest {
        val failing = FakeNotes.failing()
        val feature = TranscribeFeature(TranscribeDeps(audioIn = FakeMic(endless = false), stt = { stt }, notes = failing))
        val h = Harness(this, mapOf<PortKey<*>, Port>(TranscribePort to port), feature)
        h.config[TranscribeFeature.ID] = mapOf(TranscribeFeature.SAVE_TO_NOTES to SettingValue.Flag(true))
        h.start()
        h.ready()
        glasses(TranscribeRequest.Opened)
        advanceTimeBy(5.seconds)
        glasses(TranscribeRequest.Closed)
        assertTrue(h.logs.any { "notes folder gone" in it })
        assertFalse(TranscribeFeature().start())
    }

    @Test
    fun aTranscriptTheNotesBackEndRefusesIsKeptOnThisDevice() = runTest {
        val local = MemoryNotes()
        val notes = NotesFeature(NotesDeps({ FlakyNotes() }, local = local))
        val feature = TranscribeFeature(TranscribeDeps(audioIn = FakeMic(endless = false), stt = { stt }, notes = notes))
        val h = Harness(this, mapOf<PortKey<*>, Port>(TranscribePort to port), feature)
        h.config[TranscribeFeature.ID] = mapOf(TranscribeFeature.SAVE_TO_NOTES to SettingValue.Flag(true))
        h.start()
        h.ready()
        glasses(TranscribeRequest.Opened)
        advanceTimeBy(5.seconds)
        glasses(TranscribeRequest.Closed)
        assertEquals("What time is it?", local.notes.single().body)
    }
}
