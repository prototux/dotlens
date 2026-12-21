package net.prototux.dotlens.device.g2.transport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import net.prototux.dotlens.core.device.FrameTrace
import net.prototux.dotlens.core.device.TracedFrame
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.BleCentral
import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.core.link.HeartbeatKind
import net.prototux.dotlens.core.link.HeartbeatPlan
import net.prototux.dotlens.core.link.LinkEngine
import net.prototux.dotlens.core.link.LinkMetric
import net.prototux.dotlens.core.link.LinkMode
import net.prototux.dotlens.core.link.LinkPolicy
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.core.link.ProbeKind
import net.prototux.dotlens.core.link.ProbePlan
import net.prototux.dotlens.core.link.ReviveStep
import net.prototux.dotlens.core.link.ScanFilter
import net.prototux.dotlens.device.g2.frame.AaFrame
import net.prototux.dotlens.device.g2.frame.AaMessage
import net.prototux.dotlens.device.g2.frame.ProtoPeek
import net.prototux.dotlens.device.g2.link.G2LinkConfig
import net.prototux.dotlens.device.g2.protocol.Inbound
import net.prototux.dotlens.device.g2.protocol.ServiceTable

/** The link host against one scripted lens, on virtual time: reply matching, msgIds and link control order. */
class G2HostTest {
    private class Recorder : G2Host.Delegate {
        val states = mutableListOf<LinkState>()
        val metrics = mutableListOf<LinkMetric>()
        var revive: suspend (List<ReviveStep>) -> ReviveStep? = { null }
        var probe: () -> G2Request? = { null }

        override suspend fun onInbound(lens: Lens, inbound: Inbound) = Unit
        override fun onState(lens: Lens, from: LinkState, to: LinkState, reason: String?) {
            states += to
        }

        override fun onMetric(metric: LinkMetric) {
            metrics += metric
        }

        override suspend fun revive(lens: Lens, steps: List<ReviveStep>): ReviveStep? = revive(steps)
        override fun heartbeat(lens: Lens, kind: HeartbeatKind): G2Request? = null
        override fun probe(lens: Lens, kind: ProbeKind): G2Request? = probe()
        override fun log(message: String) = Unit
    }

    private class Rig(val host: G2Host, val link: FakeG2Link, val recorder: Recorder, val job: Job)

    private val basePolicy: LinkPolicy = G2LinkConfig.policy.copy(initSteps = emptyList(), reviveSteps = emptyMap())

    private fun TestScope.rig(policy: LinkPolicy = basePolicy, probe: ProbePlan = ProbePlan(emptyMap()), trace: FrameTrace? = null): Rig {
        val link = FakeG2Link(ADDR)
        val central = object : BleCentral {
            override fun scan(filter: ScanFilter) = emptyFlow<Nothing>()
            override fun link(addr: BdAddr) = link
        }
        val clock = object : Clock {
            override fun now() = Instant.fromEpochMilliseconds(testScheduler.currentTime)
        }
        val recorder = Recorder()
        val host = G2Host(central, clock, LinkEngine(policy, HeartbeatPlan.NONE, probe), recorder, trace = trace)
        val job = backgroundScope.launch { host.run(mapOf(Lens.Right to ADDR)) }
        runCurrent()
        assertEquals(LinkState.Ready, recorder.states.last())
        return Rig(host, link, recorder, job)
    }

    private fun hub(timeout: Duration? = null, purpose: FramePurpose = FramePurpose.Content) =
        G2Request(ServiceTable.EVENHUB, Lens.Right, timeout = timeout, purpose = purpose) { id -> FakeG2Link.head(KEEPALIVE, id) }

    @Test
    fun aStrayFrameWithTheSameMsgIdDoesNotAnswerARequest() = runTest {
        val r = rig()
        val reply = async { r.host.send(hub()) }
        runCurrent()
        val req = r.link.requests.single()
        val id = ProtoPeek.head(req.payload)!!.msgId!!
        // A 09-00 frame (flags 0x00) whose f2 is the glasses' own counter (G2_BLE_PROTOCOL.md §10), equal by chance.
        r.link.notify(AaMessage(AaFrame.TYPE_RSP, 0, ServiceTable.G2_SETTING, 0, FakeG2Link.head(2, id)))
        runCurrent()
        assertFalse(reply.isCompleted, "a frame of another service must not complete the request")
        assertTrue(r.recorder.metrics.any { it is LinkMetric.UnmatchedAck }, "the stray key is still counted")

        r.link.notify(FakeG2Link.echo(req))
        runCurrent()
        val replied = assertIs<G2Reply.Replied>(reply.await())
        assertEquals(ServiceTable.EVENHUB, replied.inbound.message.sid)
    }

    @Test
    fun everyRequestIsAnsweredAcrossTheMsgIdWrap() = runTest {
        val r = rig()
        r.link.respond = { listOf(FakeG2Link.echo(it)) }
        val replies = List(300) { r.host.send(hub(timeout = 1.seconds)) }
        val ids = r.link.requests.map { ProtoPeek.head(it.payload)?.msgId }
        assertTrue(ids.all { it != null && it in 1..255 }, "a msgId of 0 is not on the wire (proto3), so it cannot be matched")
        assertEquals(300, replies.count { it is G2Reply.Replied }, "replies: ${replies.groupingBy { it }.eachCount()}")
    }

    @Test
    fun aRecoveryDisconnectFinishesBeforeTheReconnect() = runTest {
        val step = ReviveStep("revive")
        val r = rig(policy = basePolicy.copy(reviveSteps = mapOf(LinkMode.Native to listOf(step))))
        var revives = 0
        // The first revive fails after 11 s: Disconnect and Reconnect then come in one engine output.
        r.recorder.revive = {
            delay(11.seconds)
            if (revives++ == 0) step else null
        }
        r.link.disconnectTakes = 100.milliseconds
        r.link.calls.clear()
        advanceTimeBy(30.seconds)
        r.link.drop()
        advanceTimeBy(25.seconds)
        runCurrent()
        assertEquals(listOf("connect", "disconnect", "disconnected", "connect"), r.link.calls)
        assertEquals(LinkState.Ready, r.recorder.states.last())
    }

    @Test
    fun aDeadSlotIsProbedWhileOnlyTimedRequestsFlow() = runTest {
        // The G2 native case: port requests time out after 5 s and the glasses answer nothing (fix 12).
        val r = rig(probe = ProbePlan(mapOf(LinkMode.Native to ProbeKind("test"))))
        r.recorder.probe = { hub(purpose = FramePurpose.Probe) }
        val replies = List(6) { r.host.send(hub(timeout = 5.seconds)) }
        assertTrue(replies.all { it is G2Reply.TimedOut || it is G2Reply.Failed }, "$replies")
        assertTrue(LinkState.Probing in r.recorder.states, "states: ${r.recorder.states}")
        assertTrue(LinkState.Recovering in r.recorder.states, "an unanswered probe recovers the link")
    }

    @Test
    fun withoutAProbeFrameTheLinkStaysReady() = runTest {
        // Hardware test 1: "[Left] no probe frame" was followed by "probe not acked" and a teardown (I110).
        val r = rig(probe = ProbePlan(mapOf(LinkMode.Native to ProbeKind("test"))))
        r.recorder.probe = { null }
        val replies = List(8) { r.host.send(hub(timeout = 5.seconds)) }
        assertTrue(replies.all { it is G2Reply.TimedOut }, "$replies")
        assertFalse(LinkState.Probing in r.recorder.states, "states: ${r.recorder.states}")
        assertFalse(LinkState.Recovering in r.recorder.states)
    }

    @Test
    fun aRequestThatMeetsTheShutdownIsAnsweredEvenUncancellably() = runTest {
        val r = rig()
        // Both sides stop in the same instant: the request is posted before the host's actor sees its cancel.
        val goodbye = async { withContext(NonCancellable) { r.host.send(hub(timeout = 5.seconds)) } }
        r.job.cancel()
        advanceTimeBy(60.seconds)
        runCurrent()
        assertTrue(goodbye.isCompleted, "a plugin's NonCancellable close hung here and froze the session restart")
        assertEquals(G2Reply.Failed(PortResult.NotConnected), goodbye.await())
        assertEquals(G2Reply.Failed(PortResult.NotConnected), r.host.send(hub()), "and after the stop")
    }

    @Test
    fun aCancelledCallersQueuedFrameNeverGoesOut() = runTest {
        val r = rig()
        val first = async { r.host.send(hub(timeout = 5.seconds)) }
        runCurrent()
        val second = launch { r.host.send(hub(timeout = 5.seconds)) }
        runCurrent()
        assertEquals(1, r.link.requests.size, "the second waits for the first one's ack")
        second.cancel()
        runCurrent()
        r.link.notify(FakeG2Link.echo(r.link.requests.single()))
        advanceTimeBy(1.seconds)
        assertIs<G2Reply.Replied>(first.await())
        assertEquals(1, r.link.requests.size, "nobody waits for the second any more")
    }

    @Test
    fun aReviveIsCancelledWithItsConnection() = runTest {
        val step = ReviveStep("revive")
        val r = rig(policy = basePolicy.copy(reviveSteps = mapOf(LinkMode.Native to listOf(step))))
        var started = 0
        var finished = 0
        r.recorder.revive = {
            started++
            delay(15.seconds)
            finished++
            null
        }
        advanceTimeBy(30.seconds)
        r.link.drop()
        advanceTimeBy(1.seconds)
        assertEquals(1, started)
        r.link.drop()
        advanceTimeBy(12.seconds)
        assertEquals(2, started)
        advanceTimeBy(20.seconds)
        assertEquals(1, finished, "the first run must not report into the second connection")
        assertEquals(LinkState.Ready, r.recorder.states.last())
    }

    @Test
    fun aReplyToAWriteOnlyRequestIsNotUnmatched() = runTest {
        val r = rig()
        r.link.respond = { listOf(FakeG2Link.echo(it)) }
        val reply = r.host.send(G2Request(ServiceTable.DEV_CONFIG, Lens.Right, ReplyKey.None) { id -> FakeG2Link.head(14, id) })
        runCurrent()
        assertEquals(G2Reply.Written, reply)
        assertTrue(r.recorder.metrics.none { it is LinkMetric.UnmatchedAck }, "${r.recorder.metrics}")
    }

    @Test
    fun theFrameTraceSeesEveryMessageBothWaysOnlyWhileOn() = runTest {
        val trace = object : FrameTrace {
            override var enabled = false
            val frames = mutableListOf<TracedFrame>()
            override fun record(frame: TracedFrame) {
                frames += frame
            }
        }
        val r = rig(trace = trace)
        r.link.respond = { listOf(FakeG2Link.echo(it)) }
        r.host.send(hub())
        assertTrue(trace.frames.isEmpty(), "off by default")
        trace.enabled = true
        r.host.send(hub())
        runCurrent()
        assertEquals(listOf(true, false), trace.frames.map { it.outgoing })
        assertTrue(trace.frames.all { it.sid == ServiceTable.EVENHUB && it.lens == Lens.Right && it.msgId != null })
        assertEquals(trace.frames[0].msgId, trace.frames[1].msgId)
    }

    private companion object {
        val ADDR = BdAddr.of("02:00:00:B2:CD:50")

        /** `e0-20 f1=12`, the Hub keepalive command. */
        const val KEEPALIVE = 12
    }
}
