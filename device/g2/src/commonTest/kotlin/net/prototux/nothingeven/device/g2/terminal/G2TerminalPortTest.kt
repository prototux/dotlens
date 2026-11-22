package net.prototux.nothingeven.device.g2.terminal

import g2.terminal.TerminalCommandId
import g2.terminal.TerminalContentKind
import g2.terminal.TerminalDataPackage
import g2.terminal.TerminalErrorCode
import g2.terminal.TerminalQueryReply
import g2.terminal.TerminalSessionState
import g2.terminal.TerminalSessionSwitchRequest
import g2.terminal.TerminalStartRequest
import g2.terminal.TerminalVoiceCmd
import g2.terminal.TerminalVoiceInput
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.terminal.TerminalAgent
import net.prototux.nothingeven.core.device.terminal.TerminalRequest
import net.prototux.nothingeven.core.device.terminal.TerminalSessionItem
import net.prototux.nothingeven.core.device.terminal.TerminalUpdate
import net.prototux.nothingeven.core.device.terminal.TerminalVoice
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds
import net.prototux.nothingeven.core.device.terminal.TerminalContentKind as Kind
import net.prototux.nothingeven.core.device.terminal.TerminalSessionState as State

@OptIn(ExperimentalCoroutinesApi::class)
class G2TerminalPortTest {
    private fun TestScope.port(t: FakeTransport) = G2TerminalPort(t, 1.seconds, sleep = { delay(it) })

    private fun FakeTransport.packages() = sent.map { TerminalDataPackage.ADAPTER.decode(it.payload) }

    @Test
    fun updatesBecomeTheirCommandWithTheirPayload() = runTest {
        val t = FakeTransport()
        val p = port(t)
        val open = TerminalUpdate.Open(
            listOf(TerminalAgent(1, "Claude")),
            listOf(TerminalSessionItem(7, "fix the build", 1, State.Thinking)),
            current = 7,
        )
        assertEquals(PortResult.Ok, p.send(open))
        p.send(TerminalUpdate.Upsert(7, 3, Kind.ToolActivity, "Bash: ls"))
        p.send(TerminalUpdate.Query(7, 2, "Bash: rm -rf build?", listOf("Allow", "Deny")))

        val (o, u, q) = t.packages()
        assertEquals(TerminalCommandId.TERMINAL_OPEN, o.commandId)
        assertEquals("Claude", o.open_!!.agents.single().displayName.utf8())
        val item = o.open_!!.sessionList!!.sessions.single()
        assertEquals(7, o.open_!!.sessionList!!.currentSessionId)
        assertEquals(TerminalSessionState.SESSION_STATE_THINKING, item.state)
        assertEquals("fix the build", item.title.utf8())
        assertEquals(TerminalCommandId.TERMINAL_CONTENT_UPSERT, u.commandId)
        assertEquals(TerminalContentKind.CONTENT_KIND_TOOL_ACTIVITY, u.contentUpsert!!.kind)
        assertEquals(3, u.contentUpsert!!.contentId)
        assertEquals(TerminalCommandId.TERMINAL_QUERY, q.commandId)
        assertEquals(listOf(1, 2), q.query!!.options.map { it.optionId })
        assertEquals(listOf(o, u, q).map { it.magicRandom }, t.sent.map { it.msgId })
    }

    @Test
    fun glassesNotifiesBecomeRequestsAndOptionIdsAreIndexes() = runTest {
        val p = port(FakeTransport())
        backgroundScope.launch { p.run() }
        val got = async { p.requests.take(3).toList() }
        runCurrent()
        p.onInbound(Lens.Right, true, TerminalDataPackage(commandId = TerminalCommandId.TERMINAL_START_REQUEST, startRequest = TerminalStartRequest()))
        // The left lens and replies are not the wearer's requests.
        p.onInbound(Lens.Left, true, TerminalDataPackage(startRequest = TerminalStartRequest()))
        p.onInbound(Lens.Right, false, TerminalDataPackage(startRequest = TerminalStartRequest()))
        p.onInbound(Lens.Right, true, TerminalDataPackage(queryReply = TerminalQueryReply(queryId = 4, optionId = 2)))
        p.onInbound(Lens.Right, true, TerminalDataPackage(voiceInput = TerminalVoiceInput(cmd = TerminalVoiceCmd.VOICE_CONFIRM)))
        runCurrent()
        assertEquals(
            listOf(TerminalRequest.Start, TerminalRequest.QueryReply(4, 1), TerminalRequest.Voice(TerminalVoice.Confirm)),
            got.await(),
        )
    }

    @Test
    fun aSwitchRequestCarriesTheNotificationFlag() {
        val r = TerminalInbound.request(TerminalDataPackage(sessionSwitchRequest = TerminalSessionSwitchRequest(9, fromNotification = true)))
        assertEquals(TerminalRequest.SwitchSession(9, fromNotification = true), r)
    }

    @Test
    fun heartbeatsOnlyWhileTheAppIsOpen() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        delay(12.seconds)
        assertEquals(0, t.sent.size)
        p.send(TerminalUpdate.Open(emptyList(), emptyList(), 0))
        delay(G2TerminalPort.HEARTBEAT_INTERVAL * 2 + 1.seconds)
        assertEquals(2, t.packages().count { it.commandId == TerminalCommandId.TERMINAL_HEART_BEAT })
        p.send(TerminalUpdate.Close())
        val before = t.sent.size
        delay(G2TerminalPort.HEARTBEAT_INTERVAL * 3)
        assertEquals(before, t.sent.size)
    }

    @Test
    fun aCommRespWithAnErrorIsARefusal() = runTest {
        val t = FakeTransport { s ->
            FakeTransport.reply(
                G2TerminalPort.SID,
                PbWriter().varint(1, TerminalCommandId.TERMINAL_COMM_RESP.value).varint(2, s.msgId)
                    .message(40, PbWriter().varint(1, TerminalErrorCode.TERMINAL_ERR_FAIL.value)).encode(),
            )
        }
        val r = port(t).send(TerminalUpdate.State(1, State.Idle))
        assertIs<PortResult.Rejected>(r)
        assertEquals(TerminalErrorCode.TERMINAL_ERR_FAIL.value, r.code)
    }
}
