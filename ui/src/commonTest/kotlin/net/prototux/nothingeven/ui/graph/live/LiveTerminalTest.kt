package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.terminal.AgentSession
import net.prototux.nothingeven.core.providers.terminal.AgentState
import net.prototux.nothingeven.core.providers.terminal.Liveness
import net.prototux.nothingeven.core.providers.terminal.PromptAccepted
import net.prototux.nothingeven.core.providers.terminal.ServerInfo
import net.prototux.nothingeven.core.providers.terminal.StreamItem
import net.prototux.nothingeven.core.providers.terminal.TerminalServer
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.TerminalSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The Terminal screen's list says in plain words where agentd runs each session (I108). */
class LiveTerminalTest {
    private class Listing(private val listed: List<AgentSession>) : TerminalServer {
        override val agents = listOf("claude", "codex")
        override suspend fun info(provider: String?) = ProviderResult.Ok(ServerInfo("claude", "0.1.0", ""))
        override suspend fun sessions(limit: Int) = ProviderResult.Ok(listed)
        override suspend fun status(sessionId: String, provider: String?) = ProviderResult.Ok(AgentState.Idle)
        override suspend fun prompt(text: String, sessionId: String?, provider: String?) = ProviderResult.Ok(PromptAccepted("x", "claude"))
        override suspend fun permission(sessionId: String, decision: String, provider: String?, toolUseId: String?) = ProviderResult.Ok(Unit)
        override suspend fun answer(sessionId: String, answers: Map<String, String>, provider: String?, toolUseId: String?) = ProviderResult.Ok(Unit)
        override suspend fun interrupt(sessionId: String, provider: String?) = ProviderResult.Ok(Unit)
        override fun events(sessionId: String, provider: String?): Flow<StreamItem> = emptyFlow()
    }

    @Test
    fun livenessIsShownInPlainWordsAndOnlyWhenTheServerSendsIt() = runTest {
        val listed = listOf(
            AgentSession("a", "In tmux", "claude", AgentState.Busy, liveness = Liveness.Terminal, drive = "tmux", canApprove = true),
            AgentSession("b", "Bare", "claude", AgentState.Idle, readOnly = true, liveness = Liveness.Terminal, drive = "none", canApprove = false),
            AgentSession("c", "Hosted", "claude", AgentState.Idle, liveness = Liveness.Hosted, drive = "hosted", canApprove = true),
            AgentSession("d", "Old", "codex", AgentState.Idle, liveness = Liveness.Ended, drive = "hosted"),
            AgentSession("e", "Pi job", "pi", AgentState.Idle, readOnly = true, liveness = Liveness.Unknown),
            AgentSession("f", "even-terminal", "claude", AgentState.Idle, readOnly = true),
        )
        val sessions = assertIs<Loaded.Ok<List<TerminalSession>>>(LiveTerminal { Listing(listed) }.sessions()).value
        assertEquals(
            listOf(
                "open in a terminal, prompts via tmux",
                "open in a terminal that cannot take prompts from here; its requests cannot be answered from here",
                "run by the server",
                "ended, a prompt resumes it",
                "not known whether it runs",
                null,
            ),
            sessions.map { it.liveness },
        )
        assertEquals("pi", sessions[4].provider)
        assertEquals(listOf("busy", "idle, read-only"), sessions.take(2).map { it.status })
    }
}
