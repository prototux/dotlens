package net.prototux.nothingeven.core.features.terminal

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.device.terminal.TerminalAgent
import net.prototux.nothingeven.core.device.terminal.TerminalContentKind
import net.prototux.nothingeven.core.device.terminal.TerminalError
import net.prototux.nothingeven.core.device.terminal.TerminalPort
import net.prototux.nothingeven.core.device.terminal.TerminalRequest
import net.prototux.nothingeven.core.device.terminal.TerminalSessionItem
import net.prototux.nothingeven.core.device.terminal.TerminalSessionState
import net.prototux.nothingeven.core.device.terminal.TerminalUpdate
import net.prototux.nothingeven.core.device.terminal.TerminalVoice
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.Harness
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.stt.SttOptions
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.stt.Transcript
import net.prototux.nothingeven.core.providers.stt.Utterance
import net.prototux.nothingeven.core.providers.terminal.AgentSession
import net.prototux.nothingeven.core.providers.terminal.AgentState
import net.prototux.nothingeven.core.providers.terminal.PermissionOption
import net.prototux.nothingeven.core.providers.terminal.Phase
import net.prototux.nothingeven.core.providers.terminal.PromptAccepted
import net.prototux.nothingeven.core.providers.terminal.ServerInfo
import net.prototux.nothingeven.core.providers.terminal.StreamItem
import net.prototux.nothingeven.core.providers.terminal.TerminalEvent
import net.prototux.nothingeven.core.providers.terminal.TerminalServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakeTerminalPort : TerminalPort {
    override val requests = MutableSharedFlow<TerminalRequest>(extraBufferCapacity = 16)
    val sent = mutableListOf<TerminalUpdate>()

    override suspend fun send(update: TerminalUpdate): PortResult {
        sent += update
        return PortResult.Ok
    }

    inline fun <reified U : TerminalUpdate> of(): List<U> = sent.filterIsInstance<U>()
}

/** A fake even-terminal: scripted sessions, one hot event stream per session, every call recorded. */
class FakeTerminalServer(var sessions: List<AgentSession>) : TerminalServer {
    override val agents = listOf("claude", "codex")
    val calls = mutableListOf<String>()
    val streams = mutableMapOf<String, MutableSharedFlow<StreamItem>>()
    var down = false

    /** Answers (permission, question) the server refuses before it takes one. */
    var refuseAnswers = 0

    /** Sessions whose `/status` the server does not know: a prompt to them is refused as read-only. */
    var notStarted = emptySet<String>()

    /** What `/prompt` to an existing session and the answers fail with (agentd's 409s); null: they succeed. */
    var promptFailure: ProviderError? = null
    var answerFailure: ProviderError? = null

    /** The state `/status` reports. */
    var live = AgentState.Idle

    /** The `toolUseId` of every permission and question answer, in order. */
    val toolUseIds = mutableListOf<String?>()

    fun stream(id: String) = streams.getOrPut(id) { MutableSharedFlow(extraBufferCapacity = 64) }

    override suspend fun info(provider: String?) = ProviderResult.Ok(ServerInfo("claude", "0.10.4", "opus"))

    override suspend fun sessions(limit: Int): ProviderResult<List<AgentSession>> =
        if (down) ProviderResult.Failed(ProviderError.Network("refused")) else ProviderResult.Ok(sessions)

    override suspend fun status(sessionId: String, provider: String?): ProviderResult<AgentState> {
        calls += "status $sessionId"
        return ProviderResult.Ok(live)
    }

    override suspend fun prompt(text: String, sessionId: String?, provider: String?): ProviderResult<PromptAccepted> {
        if (sessionId in notStarted) return ProviderResult.Failed(ProviderError.Http(404, "read-only session"))
        calls += "prompt $sessionId $provider: $text"
        promptFailure?.takeIf { sessionId != null }?.let { return ProviderResult.Failed(it) }
        return ProviderResult.Ok(PromptAccepted(sessionId ?: "new-1", provider ?: "claude"))
    }

    override suspend fun permission(sessionId: String, decision: String, provider: String?, toolUseId: String?): ProviderResult<Unit> {
        calls += "permission $sessionId $decision"
        toolUseIds += toolUseId
        answerFailure?.let { return ProviderResult.Failed(it) }
        if (refuseAnswers > 0) return ProviderResult.Failed(ProviderError.Network("refused")).also { refuseAnswers-- }
        return ProviderResult.Ok(Unit)
    }

    override suspend fun answer(sessionId: String, answers: Map<String, String>, provider: String?, toolUseId: String?): ProviderResult<Unit> {
        calls += "answer $sessionId $answers"
        toolUseIds += toolUseId
        answerFailure?.let { return ProviderResult.Failed(it) }
        return ProviderResult.Ok(Unit)
    }

    override suspend fun interrupt(sessionId: String, provider: String?): ProviderResult<Unit> {
        calls += "interrupt $sessionId $provider"
        return ProviderResult.Ok(Unit)
    }

    override fun events(sessionId: String, provider: String?): Flow<StreamItem> =
        stream(sessionId).onStart { calls += "events $sessionId $provider"; emit(StreamItem.Connected) }
}

class TerminalFeatureTest {
    private val sessions = listOf(
        AgentSession("uuid-a", "Fix the build", "claude", AgentState.Busy),
        AgentSession("uuid-b", "", "codex", AgentState.Awaiting),
    )

    private class Rig(val h: Harness, val port: FakeTerminalPort, val server: FakeTerminalServer)

    private fun TestScope.rig(server: FakeTerminalServer? = FakeTerminalServer(sessions), deps: (FakeTerminalServer?) -> TerminalDeps = { s -> TerminalDeps(server = { s }) }): Rig {
        val port = FakeTerminalPort()
        val h = Harness(this, mapOf(TerminalPort to port), TerminalFeature(deps(server)))
        h.config[TerminalFeature.ID] = mapOf(Feature.ENABLED to SettingValue.Flag(true))
        h.start()
        h.ready()
        return Rig(h, port, server ?: FakeTerminalServer(emptyList()))
    }

    private fun TestScope.wearer(r: Rig, request: TerminalRequest) {
        r.port.requests.tryEmit(request)
        testScheduler.runCurrent()
    }

    @Test
    fun openingTheAppSendsTheAgentsAndTheSessionList() = runTest {
        val r = rig()
        wearer(r, TerminalRequest.Start)
        assertEquals(
            TerminalUpdate.Open(
                listOf(TerminalAgent(1, "Claude"), TerminalAgent(2, "Codex")),
                listOf(
                    TerminalSessionItem(1, "Fix the build", 1, TerminalSessionState.Thinking),
                    TerminalSessionItem(2, "Untitled", 2, TerminalSessionState.AwaitUser),
                ),
                current = 0,
            ),
            r.port.sent.single(),
        )
    }

    @Test
    fun withoutAServerOrWithItDownTheAppIsClosedWithTheReason() = runTest {
        val none = rig(server = null, deps = { TerminalDeps() })
        wearer(none, TerminalRequest.Start)
        assertEquals(TerminalUpdate.Close(TerminalError.NoHost), none.port.sent.single())

        val down = FakeTerminalServer(sessions).apply { this.down = true }
        val r = rig(server = down)
        wearer(r, TerminalRequest.Start)
        assertEquals(TerminalUpdate.Close(TerminalError.HostOffline), r.port.sent.single())
    }

    @Test
    fun aSwitchWatchesTheSessionAndItsEventsReachTheGlasses() = runTest {
        val r = rig()
        wearer(r, TerminalRequest.Start)
        wearer(r, TerminalRequest.SwitchSession(2, fromNotification = false))
        assertTrue("events uuid-b codex" in r.server.calls)
        r.server.stream("uuid-b").emit(StreamItem.Event(1, TerminalEvent.UserPrompt("add tests")))
        r.server.stream("uuid-b").emit(StreamItem.Event(2, TerminalEvent.Status(Phase.TextStart)))
        r.server.stream("uuid-b").emit(StreamItem.Event(3, TerminalEvent.TextDelta("On it.")))
        testScheduler.runCurrent()
        val after = r.port.sent.drop(1)
        assertEquals(TerminalUpdate.SwitchResult(ok = true), after[0])
        assertEquals(TerminalUpdate.SessionChanged(2), after[1])
        assertTrue(TerminalUpdate.Upsert(2, 1, TerminalContentKind.UserInput, "add tests") in after)
        assertTrue(TerminalUpdate.Upsert(2, 2, TerminalContentKind.AgentResult, "On it.") in after)
        assertTrue(TerminalUpdate.State(2, TerminalSessionState.Responding) in after)
    }

    @Test
    fun aQueryReplyAnswersThePermissionRequestWithItsKey() = runTest {
        val r = rig()
        wearer(r, TerminalRequest.Start)
        wearer(r, TerminalRequest.SwitchSession(1, fromNotification = false))
        val options = listOf(PermissionOption("Allow", "allow"), PermissionOption("Deny", "deny"))
        r.server.stream("uuid-a").emit(StreamItem.Event(9, TerminalEvent.PermissionRequest("Bash", "rm -rf build", "", "tu", options)))
        testScheduler.runCurrent()
        val query = r.port.of<TerminalUpdate.Query>().single()
        assertEquals(listOf("Allow", "Deny"), query.options)
        wearer(r, TerminalRequest.QueryReply(query.query, 1))
        assertTrue("permission uuid-a deny" in r.server.calls)
        assertEquals(listOf<String?>("tu"), r.server.toolUseIds, "the request's id goes with the answer")
        wearer(r, TerminalRequest.Interrupt(1))
        assertTrue("interrupt uuid-a claude" in r.server.calls)
    }

    @Test
    fun anAnswerTheServerRefusesCanBeGivenAgain() = runTest {
        val r = rig()
        r.server.refuseAnswers = 1
        wearer(r, TerminalRequest.Start)
        wearer(r, TerminalRequest.SwitchSession(1, fromNotification = false))
        val options = listOf(PermissionOption("Allow", "allow"), PermissionOption("Deny", "deny"))
        r.server.stream("uuid-a").emit(StreamItem.Event(9, TerminalEvent.PermissionRequest("Bash", "rm -rf build", "", "tu", options)))
        testScheduler.runCurrent()
        val query = r.port.of<TerminalUpdate.Query>().single()
        wearer(r, TerminalRequest.QueryReply(query.query, 0))
        assertTrue(r.port.of<TerminalUpdate.Error>().isNotEmpty(), "the refusal reaches the glasses")
        wearer(r, TerminalRequest.QueryReply(query.query, 0))
        assertEquals(listOf("permission uuid-a allow", "permission uuid-a allow"), r.server.calls.filter { it.startsWith("permission") })
        wearer(r, TerminalRequest.QueryReply(query.query, 0))
        assertEquals(2, r.server.calls.count { it.startsWith("permission") }, "accepted once: no longer pending")
    }

    @Test
    fun aDeadStreamIsReportedOnceAsHostOffline() = runTest {
        val r = rig()
        wearer(r, TerminalRequest.Start)
        wearer(r, TerminalRequest.SwitchSession(1, fromNotification = false))
        r.server.stream("uuid-a").emit(StreamItem.Down("no data for 45s"))
        r.server.stream("uuid-a").emit(StreamItem.Down("HTTP 502"))
        testScheduler.runCurrent()
        assertEquals(listOf(TerminalUpdate.Error(TerminalError.HostOffline)), r.port.of<TerminalUpdate.Error>())
    }

    @Test
    fun aSpokenPromptStartsANewSessionForThePickedAgent() = runTest {
        val stt = object : SttProvider {
            override suspend fun transcribe(utterance: Utterance, o: SttOptions) =
                ProviderResult.Ok(Transcript("list the files", final = true))
        }
        val mic = object : AudioIn {
            override val name = "fake"
            override fun capture(): Flow<Pcm16k> = flow {
                emit(Pcm16k(ShortArray(SPOKEN)))
                awaitCancellation()
            }
        }
        val r = rig(deps = { s -> TerminalDeps(server = { s }, stt = { stt }, mic = { mic }) })
        wearer(r, TerminalRequest.Start)
        wearer(r, TerminalRequest.NewSession(agent = 2))
        assertEquals(TerminalUpdate.NewSessionStart(2), r.port.sent.last())
        wearer(r, TerminalRequest.Voice(TerminalVoice.Start))
        wearer(r, TerminalRequest.Voice(TerminalVoice.StopManual))
        assertEquals(TerminalUpdate.Asr("list the files", sentenceFinal = true, allFinal = true), r.port.of<TerminalUpdate.Asr>().single())
        wearer(r, TerminalRequest.Voice(TerminalVoice.Confirm))
        assertTrue("prompt null codex: list the files" in r.server.calls)
        assertTrue(TerminalUpdate.NewSessionResult(ok = true) in r.port.sent)
        // The new session gets the next glasses id and is watched.
        assertEquals(TerminalUpdate.SessionChanged(3), r.port.of<TerminalUpdate.SessionChanged>().last())
        assertTrue("events new-1 claude" in r.server.calls || "events new-1 codex" in r.server.calls)
    }

    @Test
    fun aReadOnlySessionIsNeverPromptedFromTheGlasses() = runTest {
        val listed = listOf(
            AgentSession("old-1", "Yesterday", "claude", AgentState.Idle, readOnly = true),
            AgentSession("gone-2", "Before the restart", "claude", AgentState.Idle),
        )
        val server = FakeTerminalServer(listed).apply { notStarted = setOf("gone-2") }
        val r = rig(server = server, deps = { s -> TerminalDeps(server = { s }, stt = { heard("go on") }, mic = { speech() }) })
        wearer(r, TerminalRequest.Start)
        for (session in 1..2) {
            wearer(r, TerminalRequest.SwitchSession(session, fromNotification = false))
            wearer(r, TerminalRequest.Voice(TerminalVoice.Start))
            wearer(r, TerminalRequest.Voice(TerminalVoice.Confirm))
        }
        assertEquals(emptyList(), r.server.calls.filter { it.startsWith("prompt") }, "listed read-only, or refused by the server's /status")
        assertEquals(List(2) { TerminalUpdate.Error(TerminalError.Fail) }, r.port.of<TerminalUpdate.Error>())
        // Once refused, the session is known read-only: no second attempt reaches the server.
        wearer(r, TerminalRequest.Voice(TerminalVoice.Start))
        wearer(r, TerminalRequest.Voice(TerminalVoice.Confirm))
        assertEquals(3, r.port.of<TerminalUpdate.Error>().size)
    }

    private fun heard(text: String) = object : SttProvider {
        override suspend fun transcribe(utterance: Utterance, o: SttOptions) = ProviderResult.Ok(Transcript(text, final = true))
    }

    private fun speech() = object : AudioIn {
        override val name = "fake"
        override fun capture(): Flow<Pcm16k> = flow {
            emit(Pcm16k(ShortArray(SPOKEN)))
            awaitCancellation()
        }
    }

    @Test
    fun voiceWithoutAMicrophoneIsAnAsrError() = runTest {
        val r = rig(deps = { s -> TerminalDeps(server = { s }, mic = { null }) })
        wearer(r, TerminalRequest.Start)
        wearer(r, TerminalRequest.Voice(TerminalVoice.Start))
        assertEquals(listOf(TerminalUpdate.Error(TerminalError.AsrFailed)), r.port.of<TerminalUpdate.Error>())
    }

    private companion object {
        const val SPOKEN = 16_000
    }
}
