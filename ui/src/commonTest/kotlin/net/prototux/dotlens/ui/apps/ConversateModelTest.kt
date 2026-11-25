package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.apps.conversate.ConversateHistoryModel
import net.prototux.nothingeven.ui.apps.conversate.ConversateModel
import net.prototux.nothingeven.ui.apps.conversate.PrepNotesModel
import net.prototux.nothingeven.ui.graph.CaptionLine
import net.prototux.nothingeven.ui.graph.ConversateSession
import net.prototux.nothingeven.ui.graph.ConversateSessionSummary
import net.prototux.nothingeven.ui.graph.EvalEvent
import net.prototux.nothingeven.ui.graph.Insights
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.DecisionBackendId
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef
import net.prototux.nothingeven.ui.settle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ConversateModelTest {
    private val laya = ProviderRef("decision", "laya")

    @Test
    fun pickingLayaSelectsItsProviderFormAndRulesLeavesTheFormAlone() = runTest {
        val graph = FakeGraph()
        val model = ConversateModel(graph, backgroundScope)
        model.setDecision(DecisionBackendId.Laya)
        runCurrent()
        val s = graph.settings.settings.value
        assertEquals(DecisionBackendId.Laya, s.apps.conversate.decision)
        assertEquals("laya", s.providers.selected["decision"])

        model.setDecision(DecisionBackendId.Rules)
        runCurrent()
        assertEquals(DecisionBackendId.Rules, graph.settings.settings.value.apps.conversate.decision)
        assertEquals("laya", graph.settings.settings.value.providers.selected["decision"], "kept for when Laya comes back")
    }

    @Test
    fun aLayaServerOffLocalhostWithoutAKeyIsFlagged() = runTest {
        val graph = FakeGraph()
        val model = ConversateModel(graph, backgroundScope)
        graph.settings.update { it.copy(providers = it.providers.withValues(laya, mapOf("base_url" to SettingValue.Text("http://gpu.lan:8000")))) }
        runCurrent()
        assertNotNull(model.state.value.layaWarning)

        graph.providers.setSecret(SecretRef(laya, "api_key"), "k")
        runCurrent()
        assertNull(model.state.value.layaWarning)
    }

    @Test
    fun cueTuningTakesOnlyTheOfferedValues() = runTest {
        val graph = FakeGraph()
        val model = ConversateModel(graph, backgroundScope)
        model.setCueSeconds(7)
        model.setMaxCuesPerMinute(2.5)
        model.setMinWords(16)
        model.setActionItemsToQuickList(false)
        runCurrent()
        val c = graph.settings.settings.value.apps.conversate
        assertEquals(10, c.cueSeconds)
        assertEquals(2.0, c.maxCuesPerMinute)
        assertEquals(16, c.minWords)
        assertEquals(false, c.actionItemsToQuickList)
    }

    @Test
    fun anEvalRunReportsProgressAndKeepsTheLastReportPerBackend() = runTest {
        val graph = FakeGraph()
        val model = ConversateModel(graph, backgroundScope)
        model.runEval(DecisionBackendId.Rules)
        runCurrent()
        val e = model.state.value.eval
        assertNull(e.running)
        assertEquals(4, e.done)
        assertEquals(Outcome.Ok("scored"), e.result)
        val report = e.reports.getValue(DecisionBackendId.Rules)
        assertEquals(0.5, report.precision)
        assertEquals(0.5, report.recall)
    }

    @Test
    fun oneEvalAtATimeAndCancellingKeepsEarlierReports() = runTest {
        val graph = FakeGraph()
        val model = ConversateModel(graph, backgroundScope)
        model.runEval(DecisionBackendId.Rules)
        runCurrent()
        graph.apps.conversate.evalEvents = {
            flow {
                emit(EvalEvent.Progress(1, 10))
                awaitCancellation()
            }
        }
        model.runEval(DecisionBackendId.Laya)
        runCurrent()
        assertEquals(DecisionBackendId.Laya, model.state.value.eval.running)
        model.runEval(DecisionBackendId.Jev)
        runCurrent()
        assertEquals(listOf("eval Rules", "eval Laya"), graph.apps.conversate.calls)

        model.cancelEval()
        runCurrent()
        assertNull(model.state.value.eval.running)
        assertEquals(Outcome.Failed("Cancelled"), model.state.value.eval.result)
        assertEquals(setOf(DecisionBackendId.Rules), model.state.value.eval.reports.keys)
    }

    @Test
    fun aPrepNoteNeedsATitleAndText() = runTest {
        val graph = FakeGraph()
        val model = PrepNotesModel(graph, backgroundScope)
        model.newNote()
        model.changeDraft("", "Ask about the budget")
        model.save()
        runCurrent()
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)
        assertTrue(graph.apps.conversate.calls.isEmpty())

        model.changeDraft(" Budget review ", "Ask about the budget")
        model.save()
        runCurrent()
        assertEquals(listOf("save Budget review"), graph.apps.conversate.calls)
        assertNull(model.state.value.draft)
        assertEquals(listOf("Budget review"), model.state.value.notes.map { it.title })
    }

    @Test
    fun aPastSessionOpensWithItsInsightsAndSendsActionItems() = runTest {
        val graph = FakeGraph()
        val at = Instant.fromEpochSeconds(0)
        graph.apps.conversate.sessions.value = listOf(
            ConversateSession(
                ConversateSessionSummary(7, at, "Vendor call", 1200, 3),
                listOf(CaptionLine(at, "hello")),
                emptyList(),
                "Agreed on terms.",
                Insights(actionItems = listOf("send the contract")),
            ),
        )
        val model = ConversateHistoryModel(graph, backgroundScope)
        settle()
        model.open(model.state.value.history.items.single())
        runCurrent()
        assertEquals("Agreed on terms.", model.state.value.history.open?.summaryText)

        model.actionItemsToQuickList(7)
        runCurrent()
        assertEquals(listOf("toQuickList 7"), graph.apps.conversate.calls)
        model.delete(7)
        settle()
        assertNull(model.state.value.history.open)
    }
}
