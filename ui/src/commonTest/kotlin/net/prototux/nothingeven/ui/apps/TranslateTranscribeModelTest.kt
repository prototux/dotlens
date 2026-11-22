package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.apps.transcribe.TranscribeModel
import net.prototux.nothingeven.ui.apps.translate.TranslateModel
import net.prototux.nothingeven.ui.graph.CaptionLine
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Transcript
import net.prototux.nothingeven.ui.graph.TranscriptSummary
import net.prototux.nothingeven.ui.providers.ProvidersModel
import net.prototux.nothingeven.ui.settle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class TranslateTranscribeModelTest {
    @Test
    fun theTargetMustBeAKnownLanguageOtherThanTheSource() = runTest {
        val graph = FakeGraph()
        val model = TranslateModel(graph, backgroundScope)
        model.setSource("fr")
        runCurrent()
        model.setTarget("fr")
        model.setTarget("auto")
        runCurrent()
        assertEquals("fr", graph.settings.settings.value.apps.translate.sourceLanguage)
        assertEquals("en", graph.settings.settings.value.apps.translate.targetLanguage)
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)

        model.setTarget("de")
        model.setShowOriginal(false)
        runCurrent()
        val t = graph.settings.settings.value.apps.translate
        assertEquals("de", t.targetLanguage)
        assertEquals(false, t.showOriginal)
    }

    @Test
    fun anAppSectionShowsOnlyItsOwnProviderKindsAndNamesTheMissingOnes() = runTest {
        val graph = FakeGraph()
        val model = ProvidersModel(graph, backgroundScope, listOf("weather", "llm", "decision"))
        runCurrent()
        assertEquals(listOf("weather", "llm"), model.state.value.forms.map { it.kind }, "in the order asked")
        assertEquals(listOf("decision"), model.state.value.missing)
    }

    @Test
    fun transcriptsAreSearchedOpenedExportedAndDeleted() = runTest {
        val graph = FakeGraph()
        val backend = graph.apps.transcribe
        backend.saved.value = listOf(transcript(1, "Standup"), transcript(2, "Dentist"))
        val model = TranscribeModel(graph, backgroundScope)
        runCurrent()
        assertEquals(listOf("Standup", "Dentist"), model.state.value.history.items.map { it.title })

        model.search("Stand")
        advanceTimeBy(100.milliseconds)
        runCurrent()
        assertEquals(2, model.state.value.history.items.size, "still typing: the search waits")
        settle()
        assertEquals(listOf("Standup"), model.state.value.history.items.map { it.title })

        model.open(model.state.value.history.items.single())
        runCurrent()
        assertEquals(listOf("hello"), model.state.value.history.open?.lines?.map { it.text })

        model.exportToNotes(1)
        runCurrent()
        assertTrue("export 1" in backend.calls)
        assertEquals(Outcome.Ok("Note 'Standup'"), model.state.value.actions.last?.outcome)

        model.delete(1)
        settle()
        assertNull(model.state.value.history.open, "the deleted transcript is closed")
        assertTrue(model.state.value.history.items.isEmpty())
    }

    @Test
    fun anUnknownSpokenLanguageIsRefused() = runTest {
        val graph = FakeGraph()
        val model = TranscribeModel(graph, backgroundScope)
        model.setLanguage("xx")
        model.setSaveToNotes(true)
        runCurrent()
        assertEquals("auto", graph.settings.settings.value.apps.transcribe.language)
        assertEquals(true, graph.settings.settings.value.apps.transcribe.saveToNotes)
    }

    private fun transcript(id: Long, title: String): Transcript {
        val at = Instant.fromEpochSeconds(1_000 * id)
        return Transcript(TranscriptSummary(id, at, title, 90, 1), listOf(CaptionLine(at, "hello")))
    }
}
