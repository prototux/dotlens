package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.apps.terminal.TerminalModel
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.TerminalSession
import net.prototux.nothingeven.ui.model.SecretRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalModelTest {
    private val token = "0123456789abcdef0123456789abcdef"

    @Test
    fun thePairingLinkFillsTheProviderAndTheTokenGoesOnlyToTheSecretStore() = runTest {
        val graph = FakeGraph()
        val model = TerminalModel(graph, backgroundScope)
        model.usePairingLink("http://100.64.0.7:3456?token=$token&defaultProvider=codex&name=desk")
        runCurrent()

        val values = graph.settings.settings.value.providers.values(TerminalModel.REF)
        assertEquals(SettingValue.Text("http://100.64.0.7:3456"), values["url"])
        assertEquals(SettingValue.Text("codex"), values["default_provider"])
        assertEquals("even_terminal", graph.settings.settings.value.providers.selected["terminal"])
        assertEquals(listOf<Pair<SecretRef, String?>>(SecretRef(TerminalModel.REF, "token") to token), graph.providers.secretWrites)
        assertFalse(token in graph.settings.settings.value.toString(), "the token is never a setting")
        val notice = model.state.value.actions.last?.outcome
        assertTrue(notice is Outcome.Ok && token !in notice.toString(), "nor in a notice: $notice")
    }

    @Test
    fun aLinkWithoutATokenOrNotALinkIsRefused() = runTest {
        val graph = FakeGraph()
        val model = TerminalModel(graph, backgroundScope)
        model.usePairingLink("http://100.64.0.7:3456")
        runCurrent()
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)
        model.usePairingLink("just words")
        runCurrent()
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)
        assertTrue(graph.providers.secretWrites.isEmpty())
        assertTrue(graph.settings.settings.value.providers.values(TerminalModel.REF).isEmpty())
    }

    @Test
    fun sessionsAreListedOrTheReasonShown() = runTest {
        val graph = FakeGraph()
        val model = TerminalModel(graph, backgroundScope)
        graph.apps.terminal.answer = Loaded.Ok(listOf(TerminalSession("a1", "fix tests", null, "claude", "idle")))
        model.listSessions()
        runCurrent()
        assertEquals(listOf("fix tests"), model.state.value.sessions.sessions.map { it.title })

        graph.apps.terminal.answer = Loaded.Failed(Outcome.Failed("401: token refused"))
        model.listSessions()
        runCurrent()
        assertTrue(model.state.value.sessions.sessions.isEmpty())
        assertEquals(Outcome.Failed("401: token refused"), model.state.value.sessions.result)
    }
}
