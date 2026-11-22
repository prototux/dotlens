package net.prototux.nothingeven.device.g2.transcribe

import g2.transcribe.TranscribeCmd
import g2.transcribe.TranscribeDataPackage
import g2.transcribe.TranscribeNotify
import g2.transcribe.eTranscribeCommandId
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
import net.prototux.nothingeven.core.device.TranscribeRequest
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class G2TranscribePortTest {
    private fun TestScope.port(t: FakeTransport) = G2TranscribePort(t, 1.seconds, sleep = { delay(it) })

    private fun FakeTransport.packages() = sent.map { TranscribeDataPackage.ADAPTER.decode(it.payload) }

    @Test
    fun theServiceIdIsTranscribe() = assertEquals("transcribe", ServiceTable.key(TranscribeMessages.SID))

    @Test
    fun captionsFollowAnOpenAndCarryTheEndFlag() = runTest {
        val t = FakeTransport()
        val p = port(t)
        assertIs<PortResult.Rejected>(p.caption("hello", final = false))
        assertEquals(PortResult.Ok, p.open())
        p.caption("hello", final = false)
        p.caption("hello world", final = true)
        p.close()
        val sent = t.packages()
        assertEquals(listOf(TranscribeCmd.OPEN, null, null, TranscribeCmd.CLOSE), sent.map { it.ctrl?.cmd })
        assertEquals(listOf(0, 1), sent.mapNotNull { it.result }.map { it.endFlag })
        assertEquals("hello world", sent[2].result!!.text.utf8())
    }

    @Test
    fun firmwareWithoutTheServiceFailsTheOpen() = runTest {
        val silent = FakeTransport { G2Reply.TimedOut }
        assertIs<PortResult.Rejected>(port(silent).open())

        val refusing = FakeTransport {
            FakeTransport.reply(
                TranscribeMessages.SID,
                PbWriter().varint(1, eTranscribeCommandId.COMM_RESP.value).varint(2, it.msgId).message(6, PbWriter().varint(1, 8)).encode(),
            )
        }
        val p = port(refusing)
        assertEquals(PortResult.Rejected(8, "transcribe: error code 8"), p.open())
        assertIs<PortResult.Rejected>(p.caption("x", final = true))
    }

    @Test
    fun notifiesBecomeRequestsAndHeartbeatsStopWhenTheGlassesClose() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        p.open()
        delay(5.seconds)
        assertEquals(1, t.packages().count { it.commandId == eTranscribeCommandId.TRANSCRIBE_HEARTBEAT })
        val got = async { p.requests.take(2).toList() }
        runCurrent()
        p.onInbound(Lens.Right, true, notify(TranscribeCmd.PAUSE))
        p.onInbound(Lens.Right, true, notify(TranscribeCmd.CLOSE))
        assertEquals(listOf(TranscribeRequest.Paused, TranscribeRequest.Closed), got.await())
        delay(10.seconds)
        assertEquals(1, t.packages().count { it.commandId == eTranscribeCommandId.TRANSCRIBE_HEARTBEAT })
    }

    private fun notify(cmd: TranscribeCmd) = TranscribeDataPackage(commandId = eTranscribeCommandId.TRANSCRIBE_NOTIFY, notify = TranscribeNotify(cmd = cmd))
}
