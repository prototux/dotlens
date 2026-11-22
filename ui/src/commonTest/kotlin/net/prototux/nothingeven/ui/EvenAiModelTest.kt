package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.evenai.EvenAiModel
import net.prototux.nothingeven.ui.graph.AiSessionSummary
import net.prototux.nothingeven.ui.graph.AiTurnEntry
import net.prototux.nothingeven.ui.graph.AskEvent
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.AssistantBackendId
import net.prototux.nothingeven.ui.model.EvenAiSettings
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.SuggestionSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class EvenAiModelTest {
    @Test
    fun aTypedQuestionStreamsItsReplyThroughThePipeline() = runTest {
        val graph = FakeGraph()
        val model = EvenAiModel(graph, backgroundScope)
        model.ask("  what time is it?  ")
        runCurrent()

        assertEquals(listOf("what time is it?"), graph.assistant.asked)
        val ask = model.state.value.ask
        assertFalse(ask.running)
        assertEquals("what time is it?", ask.question)
        assertEquals("Hello, you asked: what time is it?", ask.reply)
        assertEquals(listOf("searched the web"), ask.steps)
        assertEquals(Outcome.Ok("on the glasses"), ask.result)
    }

    @Test
    fun blankQuestionsAndATurnedOffFeatureAreRefusedWithoutARequest() = runTest {
        val graph = FakeGraph()
        val model = EvenAiModel(graph, backgroundScope)
        model.ask("   ")
        runCurrent()
        assertEquals(Outcome.Failed("Type a question first"), model.state.value.actions.last?.outcome)

        graph.settings.settings.value = graph.settings.settings.value.withFeature(Feature.EvenAi) { it.copy(enabled = false) }
        runCurrent()
        model.ask("hello")
        runCurrent()
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)
        assertTrue(graph.assistant.asked.isEmpty())
    }

    @Test
    fun aStreamWithoutDoneOrWithAnErrorEndsAsFailed() = runTest {
        val graph = FakeGraph()
        val model = EvenAiModel(graph, backgroundScope)
        graph.assistant.answer = { flow { emit(AskEvent.Reply("half")) } }
        model.ask("one")
        runCurrent()
        assertTrue(model.state.value.ask.result is Outcome.Failed)

        graph.assistant.answer = { flow { throw IllegalStateException("LLM returned 500") } }
        model.ask("two")
        runCurrent()
        assertEquals(Outcome.Failed("LLM returned 500"), model.state.value.ask.result)
        assertFalse(model.state.value.ask.running)
    }

    @Test
    fun cancellingEndsTheTurnAndAllowsTheNextOne() = runTest {
        val graph = FakeGraph()
        val model = EvenAiModel(graph, backgroundScope)
        graph.assistant.answer = {
            flow {
                emit(AskEvent.Reply("thinking"))
                awaitCancellation()
            }
        }
        model.ask("slow")
        runCurrent()
        assertTrue(model.state.value.ask.running)
        model.ask("ignored while one runs")
        runCurrent()
        assertEquals(listOf("slow"), graph.assistant.asked)

        model.cancelAsk()
        runCurrent()
        assertFalse(model.state.value.ask.running)
        assertEquals(Outcome.Failed("Cancelled"), model.state.value.ask.result)
        assertEquals("thinking", model.state.value.ask.reply, "what arrived stays readable")
    }

    @Test
    fun onlyBackendsThisBuildRunsCanBePicked() = runTest {
        val graph = FakeGraph()
        val model = EvenAiModel(graph, backgroundScope)
        model.setBackend(AssistantBackendId.Offline)
        runCurrent()
        assertEquals(AssistantBackendId.Pipeline, graph.settings.settings.value.evenAi.backend)

        model.setBackend(AssistantBackendId.Lapin)
        runCurrent()
        assertEquals(AssistantBackendId.Lapin, graph.settings.settings.value.evenAi.backend)

        val options = model.state.value.backends.associateBy { it.id }
        assertFalse(options.getValue(AssistantBackendId.Offline).available)
        assertEquals("Needs an LLM provider", options.getValue(AssistantBackendId.Pipeline).readiness?.detail)
    }

    @Test
    fun glassesSettingsAreCheckedBeforeSaving() = runTest {
        val graph = FakeGraph()
        val model = EvenAiModel(graph, backgroundScope)
        model.setAutoExit(7)
        model.setAutoExit(60)
        model.setSuggestionSource(SuggestionSource.Notifications, true)
        model.setSuggestionSource(SuggestionSource.Calendar, false)
        model.setSearchEngineUrl("ftp://search.lan")
        runCurrent()
        var s = graph.settings.settings.value.evenAi
        assertEquals(60, s.autoExitSeconds, "7 s is not a choice")
        assertTrue(SuggestionSource.Notifications in s.suggestionSources)
        assertFalse(SuggestionSource.Calendar in s.suggestionSources)
        assertEquals("", s.searchEngineUrl)
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)

        model.setSearchEngineUrl(" https://search.example ")
        runCurrent()
        s = graph.settings.settings.value.evenAi
        assertEquals("https://search.example", s.searchEngineUrl)
        model.setSearchEngineUrl("")
        runCurrent()
        assertEquals("", graph.settings.settings.value.evenAi.searchEngineUrl, "blank turns web search off")
    }

    @Test
    fun notificationSuggestionsAreOffByDefault() {
        val s = EvenAiSettings()
        assertFalse(SuggestionSource.Notifications in s.suggestionSources)
        assertTrue(s.autoExitSeconds in EvenAiSettings.AUTO_EXIT_CHOICES)
    }

    @Test
    fun historyListsEverythingThenSearchesAfterTypingStops() = runTest {
        val graph = FakeGraph()
        graph.assistant.history.saved.value = listOf(session(1, "pasta recipe"), session(2, "weather tomorrow"))
        val model = EvenAiModel(graph, backgroundScope)
        runCurrent()
        assertEquals(listOf(2L, 1L), model.state.value.history.sessions.map { it.id }, "newest first")

        model.search("p")
        advanceTimeBy(100.milliseconds)
        model.search("pa")
        advanceTimeBy(100.milliseconds)
        model.search("pasta")
        advanceTimeBy(EvenAiModel.SEARCH_DEBOUNCE + 1.milliseconds)
        runCurrent()
        assertEquals(listOf("", "pasta"), graph.assistant.history.queries, "one query once typing stops")
        assertEquals(listOf(1L), model.state.value.history.sessions.map { it.id })

        model.search("")
        runCurrent()
        assertEquals(2, model.state.value.history.sessions.size, "clearing lists everything at once")
    }

    @Test
    fun aHistoryFailureIsShownNotThrown() = runTest {
        val graph = FakeGraph()
        graph.assistant.history.failWith = IllegalStateException("database locked")
        val model = EvenAiModel(graph, backgroundScope)
        runCurrent()
        assertEquals("History unavailable: database locked", model.state.value.history.error)
    }

    @Test
    fun aConversationOpensWithItsTurnsAndCanBeDeleted() = runTest {
        val graph = FakeGraph()
        graph.assistant.history.saved.value = listOf(session(1, "pasta recipe"))
        val model = EvenAiModel(graph, backgroundScope)
        runCurrent()
        model.openSession(model.state.value.history.sessions.single())
        runCurrent()
        assertEquals("pasta recipe", model.state.value.history.open?.turns?.single()?.question)

        model.deleteSession(1)
        runCurrent()
        assertNull(model.state.value.history.open)
        assertTrue(model.state.value.history.sessions.isEmpty())
    }

    private fun session(id: Long, question: String): Pair<AiSessionSummary, List<AiTurnEntry>> {
        val at = Instant.fromEpochSeconds(1_800_000_000 + id * 60)
        return AiSessionSummary(id, at, question, 1, AssistantBackendId.Pipeline) to listOf(AiTurnEntry(at, question, "answer $id"))
    }
}
