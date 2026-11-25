package net.prototux.nothingeven.core.features.terminal

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.Pcm16k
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
import net.prototux.nothingeven.core.providers.terminal.Liveness
import net.prototux.nothingeven.core.providers.terminal.PermissionOption
import net.prototux.nothingeven.core.providers.terminal.StreamItem
import net.prototux.nothingeven.core.providers.terminal.TerminalEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Terminal feature against agentd's additions (I108): liveness, its 409s, toolUseId, expired requests, other providers. */
class TerminalAgentdTest {
    private val sessions = listOf(
        AgentSession("term-1", "In tmux", "claude", AgentState.Idle, liveness = Liveness.Terminal, drive = "tmux", canApprove = true),
        AgentSession("ended-2", "Last week", "claude", AgentState.Idle, liveness = Liveness.Ended, drive = "hosted"),
        AgentSession("pi-3", "Refactor", "pi", AgentState.Busy, liveness = Liveness.Hosted, drive = "hosted"),
        AgentSession("bare-4", "No drive", "claude", AgentState.Idle, readOnly = true, liveness = Liveness.Terminal, drive = "none"),
    )

    private class Rig(val h: Harness, val port: FakeTerminalPort, val server: FakeTerminalServer)

    private fun TestScope.rig(server: FakeTerminalServer = FakeTerminalServer(sessions)): Rig {
        val port = FakeTerminalPort()
        val deps = TerminalDeps(server = { server }, stt = { heard("go on") }, mic = { speech() })
        val h = Harness(this, mapOf(TerminalPort to port), TerminalFeature(deps))
        h.config[TerminalFeature.ID] = mapOf(Feature.ENABLED to SettingValue.Flag(true))
        h.start()
        h.ready()
        return Rig(h, port, server)
    }

    private fun TestScope.wearer(r: Rig, vararg requests: TerminalRequest) {
        for (request in requests) {
            r.port.requests.tryEmit(request)
            testScheduler.runCurrent()
        }
    }

    private fun TestScope.speak(r: Rig) = wearer(r, TerminalRequest.Voice(TerminalVoice.Start), TerminalRequest.Voice(TerminalVoice.Confirm))

    private fun TestScope.watch(r: Rig, glassesId: Int) = wearer(r, TerminalRequest.Start, TerminalRequest.SwitchSession(glassesId, fromNotification = false))

    @Test
    fun aProviderThatIsNotAnAgentIsListedByNameAndPromptedWithItsOwnName() = runTest {
        val r = rig()
        wearer(r, TerminalRequest.Start)
        val open = r.port.of<TerminalUpdate.Open>().single()
        assertEquals(TerminalSessionItem(3, "pi: Refactor", 1, TerminalSessionState.Thinking), open.sessions[2])
        assertEquals(listOf("In tmux", "Last week", "No drive"), open.sessions.filter { it.id != 3 }.map { it.title })
        wearer(r, TerminalRequest.SwitchSession(3, fromNotification = false))
        speak(r)
        assertTrue("events pi-3 pi" in r.server.calls)
        assertTrue("prompt pi-3 pi: go on" in r.server.calls)
    }

    @Test
    fun liveDrivableAndEndedSessionsArePromptedOneWithoutADriveNever() = runTest {
        val r = rig()
        for (session in listOf(1, 2, 4)) {
            watch(r, session)
            speak(r)
        }
        assertEquals(listOf("prompt term-1 claude: go on", "prompt ended-2 claude: go on"), r.server.calls.filter { it.startsWith("prompt") })
        assertEquals(listOf(TerminalUpdate.Error(TerminalError.Fail)), r.port.of<TerminalUpdate.Error>(), "only the one without a drive")
    }

    @Test
    fun aPromptTheLiveSessionCannotTakeIsReportedAndItsTextKept() = runTest {
        val r = rig()
        r.server.promptFailure = ProviderError.Http(409, "Session is waiting for an answer in the terminal", "session_live")
        watch(r, 1)
        speak(r)
        assertEquals(listOf(TerminalUpdate.Error(TerminalError.Fail)), r.port.of<TerminalUpdate.Error>())
        assertTrue(
            TerminalUpdate.Upsert(1, 1, TerminalContentKind.UserInput, "Not sent (Session is waiting for an answer in the terminal): go on") in r.port.sent,
            "${r.port.sent}",
        )
        assertTrue(r.h.logs.any { "could not take the prompt" in it })
        // Not read-only: the session may take the next one.
        r.server.promptFailure = null
        speak(r)
        assertEquals(2, r.server.calls.count { it.startsWith("prompt term-1") })
    }

    @Test
    fun answersCarryTheRequestsToolUseId() = runTest {
        val r = rig()
        watch(r, 1)
        val allow = listOf(PermissionOption("Allow", "allow"))
        r.server.stream("term-1").emit(StreamItem.Event(1, TerminalEvent.PermissionRequest("Bash", "make", "", "toolu_01", allow)))
        r.server.stream("term-1").emit(StreamItem.Event(2, TerminalEvent.PermissionRequest("Bash", "ls", "", "", allow)))
        testScheduler.runCurrent()
        val (first, second) = r.port.of<TerminalUpdate.Query>()
        wearer(r, TerminalRequest.QueryReply(first.query, 0), TerminalRequest.QueryReply(second.query, 0))
        assertEquals(listOf("toolu_01", null), r.server.toolUseIds, "none when the event carried none")
    }

    @Test
    fun aRequestNoLongerPendingRefreshesTheStateAndDropsTheOverlay() = runTest {
        val r = rig()
        r.server.answerFailure = ProviderError.Http(409, "No pending request toolu_01", "request_not_pending")
        r.server.live = AgentState.Busy
        watch(r, 1)
        r.server.stream("term-1").emit(StreamItem.Event(1, TerminalEvent.PermissionRequest("Bash", "make", "", "toolu_01", listOf(PermissionOption("Allow", "allow")))))
        testScheduler.runCurrent()
        val query = r.port.of<TerminalUpdate.Query>().single()
        wearer(r, TerminalRequest.QueryReply(query.query, 0))
        assertTrue("status term-1" in r.server.calls, "the pending state is refreshed")
        assertTrue(r.port.of<TerminalUpdate.Upsert>().any { it.kind == TerminalContentKind.Answer && it.text == "Request no longer pending" })
        assertEquals(TerminalUpdate.State(1, TerminalSessionState.Thinking), r.port.of<TerminalUpdate.State>().last(), "out of AWAIT_USER")
        assertEquals(emptyList(), r.port.of<TerminalUpdate.Error>(), "not a failure to retry")
        wearer(r, TerminalRequest.QueryReply(query.query, 0))
        assertEquals(1, r.server.calls.count { it.startsWith("permission") }, "the stale query is gone")
    }

    @Test
    fun anExpiredRequestReachesTheGlassesAndThePhoneLog() = runTest {
        val r = rig()
        watch(r, 1)
        r.server.stream("term-1").emit(StreamItem.Event(1, TerminalEvent.PermissionRequest("Bash", "make", "", "toolu_01", listOf(PermissionOption("Allow", "allow")))))
        r.server.stream("term-1").emit(StreamItem.Event(2, TerminalEvent.PermissionResult("Bash", "make", "expired")))
        testScheduler.runCurrent()
        assertTrue(r.port.of<TerminalUpdate.Upsert>().any { it.kind == TerminalContentKind.Answer && it.text == "Bash: request expired" })
        assertTrue(r.h.logs.any { "Bash permission request expired" in it }, "${r.h.logs}")
        wearer(r, TerminalRequest.QueryReply(r.port.of<TerminalUpdate.Query>().single().query, 0))
        assertEquals(emptyList(), r.server.calls.filter { it.startsWith("permission") }, "an expired request is not answered")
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

    private companion object {
        const val SPOKEN = 16_000
    }
}
