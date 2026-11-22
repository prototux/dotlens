package net.prototux.nothingeven.core.sim.terminal

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.terminal.TerminalAgent
import net.prototux.nothingeven.core.device.terminal.TerminalContentKind
import net.prototux.nothingeven.core.device.terminal.TerminalPort
import net.prototux.nothingeven.core.device.terminal.TerminalSessionItem
import net.prototux.nothingeven.core.device.terminal.TerminalSessionState
import net.prototux.nothingeven.core.device.terminal.TerminalUpdate
import net.prototux.nothingeven.core.features.FeatureConfigSource
import net.prototux.nothingeven.core.features.FeatureHost
import net.prototux.nothingeven.core.features.FeatureRegistry
import net.prototux.nothingeven.core.features.FeatureState
import net.prototux.nothingeven.core.features.terminal.TerminalDeps
import net.prototux.nothingeven.core.features.terminal.TerminalFeature
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.terminal.AgentSession
import net.prototux.nothingeven.core.providers.terminal.AgentState
import net.prototux.nothingeven.core.providers.terminal.PermissionOption
import net.prototux.nothingeven.core.providers.terminal.Phase
import net.prototux.nothingeven.core.providers.terminal.PromptAccepted
import net.prototux.nothingeven.core.providers.terminal.ServerInfo
import net.prototux.nothingeven.core.providers.terminal.StreamItem
import net.prototux.nothingeven.core.providers.terminal.TerminalEvent
import net.prototux.nothingeven.core.providers.terminal.TerminalServer
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.STEP
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The :device:g2 Terminal port and the Terminal feature against the sim's hand-decoded Terminal app. */
@OptIn(ExperimentalCoroutinesApi::class)
class TerminalOnSimTest {
    /** One session with a hot event stream; replies recorded. */
    private class Server : TerminalServer {
        override val agents = listOf("claude", "codex")
        val calls = mutableListOf<String>()
        val events = MutableSharedFlow<StreamItem>(extraBufferCapacity = 64)

        override suspend fun info(provider: String?) = ProviderResult.Ok(ServerInfo("claude", "0.10.4", "opus"))
        override suspend fun sessions(limit: Int) = ProviderResult.Ok(listOf(AgentSession("uuid-a", "Fix the build", "claude", AgentState.Idle)))
        override suspend fun status(sessionId: String, provider: String?) = ProviderResult.Ok(AgentState.Idle)
        override suspend fun prompt(text: String, sessionId: String?, provider: String?) =
            ProviderResult.Ok(PromptAccepted(sessionId ?: "new", provider ?: "claude")).also { calls += "prompt $text" }
        override suspend fun permission(sessionId: String, decision: String, provider: String?, toolUseId: String?) =
            ProviderResult.Ok(Unit).also { calls += "permission $decision" }
        override suspend fun answer(sessionId: String, answers: Map<String, String>, provider: String?, toolUseId: String?) = ProviderResult.Ok(Unit)
        override suspend fun interrupt(sessionId: String, provider: String?) = ProviderResult.Ok(Unit).also { calls += "interrupt" }
        override fun events(sessionId: String, provider: String?): Flow<StreamItem> = events.onStart { emit(StreamItem.Connected) }
    }

    @Test
    fun thePortsFramesAreWhatTheSimulatedAppDraws() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(TerminalPort))
        val open = TerminalUpdate.Open(listOf(TerminalAgent(1, "Claude")), listOf(TerminalSessionItem(4, "Fix", 1, TerminalSessionState.Idle)), 4)
        assertEquals(PortResult.Ok, port.send(open))
        assertEquals(PortResult.Ok, port.send(TerminalUpdate.State(4, TerminalSessionState.Tool)))
        assertEquals(PortResult.Ok, port.send(TerminalUpdate.Upsert(4, 1, TerminalContentKind.ToolActivity, "Bash…")))
        val v = r.glasses.terminal.view.value
        assertTrue(v.open)
        assertEquals(listOf(1 to "Claude"), v.agents)
        assertEquals(4, v.current)
        assertEquals(TerminalSim.TOOL, v.states[4])
        assertEquals(listOf("Bash…"), v.texts(4))
        assertEquals(emptyList(), v.problems)
        // Open: the port's heartbeat reaches the app.
        delay(12.seconds)
        assertTrue(r.glasses.terminal.view.value.heartbeats >= 2)
    }

    @Test
    fun aSessionIsOpenedFollowedAndItsPermissionAnsweredFromTheGlasses() = runTest {
        val r = connected()
        val server = Server()
        val feature = TerminalFeature(TerminalDeps(server = { server }))
        val host = FeatureHost(
            r.driver, FeatureRegistry(listOf(feature)), ProviderSet.Empty, FeatureConfigSource { MutableStateFlow(emptyMap()) },
            clock = r.clock, timeSource = testScheduler.timeSource,
        )
        backgroundScope.launch { host.run() }
        withTimeout(STEP) { host.states.first { it[TerminalFeature.ID] == FeatureState.Running } }
        val app = r.glasses.terminal

        app.start()
        delay(2.seconds)
        assertEquals(listOf("Fix the build"), app.view.value.sessions.map { it.title })

        app.switchTo(app.view.value.sessions.single().id)
        delay(2.seconds)
        server.events.emit(StreamItem.Event(1, TerminalEvent.UserPrompt("clean up")))
        server.events.emit(StreamItem.Event(2, TerminalEvent.Status(Phase.TextStart)))
        server.events.emit(StreamItem.Event(3, TerminalEvent.TextDelta("Removing ")))
        server.events.emit(StreamItem.Event(4, TerminalEvent.TextDelta("build/.")))
        server.events.emit(StreamItem.Event(5, TerminalEvent.Status(Phase.TextEnd)))
        server.events.emit(
            StreamItem.Event(6, TerminalEvent.PermissionRequest("Bash", "rm -rf build", "", "tu", listOf(PermissionOption("Allow", "allow"), PermissionOption("Deny", "deny")))),
        )
        delay(5.seconds)
        val v = app.view.value
        assertEquals(listOf("clean up", "Removing build/.", "Bash: rm -rf build"), v.texts())
        assertEquals(TerminalSim.AWAIT_USER, v.states[v.current])
        assertEquals("Bash: rm -rf build", v.query?.question)
        assertEquals(emptySet(), v.syncing)
        assertEquals(emptyList(), v.problems)

        app.answer(0)
        delay(2.seconds)
        assertTrue("permission allow" in server.calls)
        app.interrupt()
        delay(2.seconds)
        assertTrue("interrupt" in server.calls)
    }
}
