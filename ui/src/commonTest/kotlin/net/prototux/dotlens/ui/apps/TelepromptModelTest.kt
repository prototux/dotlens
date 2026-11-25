package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.apps.teleprompt.TelepromptModel
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Script
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.TelepromptMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TelepromptModelTest {
    @Test
    fun aScriptNeedsTextAndAnEmptyTitleBecomesItsFirstLine() = runTest {
        val graph = FakeGraph()
        val model = TelepromptModel(graph, backgroundScope)
        model.newScript()
        model.changeDraft("", "   ")
        model.saveDraft()
        runCurrent()
        assertEquals(Outcome.Failed("The script is empty"), model.state.value.actions.last?.outcome)
        assertTrue(graph.apps.teleprompt.calls.isEmpty())

        model.changeDraft("  ", "Good evening everyone\nthanks for coming")
        model.saveDraft()
        runCurrent()
        assertEquals(listOf("save Good evening everyone"), graph.apps.teleprompt.calls)
        assertNull(model.state.value.draft, "a saved draft closes the editor")
        assertEquals(6, model.state.value.scripts.single().words)
    }

    @Test
    fun readingTimeFollowsTheSavedSpeedAndOnlyOfferedSpeedsAreTaken() = runTest {
        val graph = FakeGraph()
        val model = TelepromptModel(graph, backgroundScope)
        graph.apps.teleprompt.save(Script(null, "Talk", List(280) { "word" }.joinToString(" ")))
        runCurrent()
        assertEquals(2, model.state.value.scripts.single().minutes, "280 words at 140/min")

        model.setSpeed(141)
        runCurrent()
        assertEquals(140, graph.settings.settings.value.apps.teleprompt.wordsPerMinute)
        model.setSpeed(200)
        model.setMode(TelepromptMode.AiFollow)
        runCurrent()
        assertEquals(2, model.state.value.scripts.single().minutes, "280 words at 200/min, rounded up")
        assertEquals(TelepromptMode.AiFollow, graph.settings.settings.value.apps.teleprompt.mode)
    }

    @Test
    fun startingIsRefusedWhileTheFeatureIsOff() = runTest {
        val graph = FakeGraph()
        val model = TelepromptModel(graph, backgroundScope)
        graph.settings.settings.value = graph.settings.settings.value.withFeature(Feature.Teleprompt) { it.copy(enabled = false) }
        runCurrent()
        model.start("s0")
        runCurrent()
        assertTrue(graph.apps.teleprompt.calls.isEmpty())

        graph.settings.settings.value = graph.settings.settings.value.withFeature(Feature.Teleprompt) { it.copy(enabled = true) }
        runCurrent()
        model.start("s0")
        runCurrent()
        assertEquals("s0", model.state.value.showing)
        model.stop()
        runCurrent()
        assertNull(model.state.value.showing)
    }

    @Test
    fun deletingTheEditedScriptClosesTheEditor() = runTest {
        val graph = FakeGraph()
        val model = TelepromptModel(graph, backgroundScope)
        graph.apps.teleprompt.save(Script(null, "Talk", "text"))
        runCurrent()
        model.edit(model.state.value.scripts.single().script)
        model.delete("s0")
        runCurrent()
        assertNull(model.state.value.draft)
        assertTrue(model.state.value.scripts.isEmpty())
    }
}
