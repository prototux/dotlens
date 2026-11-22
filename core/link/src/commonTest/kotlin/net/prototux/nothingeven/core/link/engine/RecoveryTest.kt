package net.prototux.nothingeven.core.link.engine

import net.prototux.nothingeven.core.link.FrameOutcome
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.LinkInput
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.core.link.LinkOutput
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.LinkState.Connecting
import net.prototux.nothingeven.core.link.LinkState.Negotiating
import net.prototux.nothingeven.core.link.LinkState.Probing
import net.prototux.nothingeven.core.link.LinkState.Ready
import net.prototux.nothingeven.core.link.LinkState.Recovering
import net.prototux.nothingeven.core.link.LinkState.Reviving
import net.prototux.nothingeven.core.link.ProbePlan
import net.prototux.nothingeven.core.link.RecoveryCause
import net.prototux.nothingeven.core.link.ReviveStep
import net.prototux.nothingeven.core.link.WriteStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** g2cc fixes 12 (watchdog, probe before recover), 13 (rate limit) and 15 (revive on reconnect). */
class RecoveryTest {
    private val auth = ReviveStep("auth")
    private val native = listOf(ReviveStep("ringRegister"), ReviveStep("notifWhitelist"))
    private val hub = native + ReviveStep("relayout")
    private val revivePolicy = testPolicy().copy(
        initSteps = listOf(auth),
        reviveSteps = mapOf(LinkMode.Native to native, LinkMode.Hub to hub),
    )

    /** Ready at T0 with one content frame (ack key 9) whose ack never comes. */
    private fun wedged(sim: Sim = Sim(), ackProbes: Boolean = true) = sim.apply {
        start()
        autoAck = { ackProbes && it.purpose == FramePurpose.Probe }
        send(ackKey = 9)
    }

    @Test
    fun sixBadTicksProbeAndAnAckedProbeKeepsTheLink() {
        // g2cc before fix 12 went straight to recovery here: 1,639 reconnects in one day.
        val sim = wedged()
        val content = sim.sent.single().token
        sim.advance(22.seconds)
        assertEquals((1..6).toList(), sim.metrics<LinkMetric.BadTick>().map { it.consecutive })
        val badTickTimes = sim.log.filter { (it.second as? LinkOutput.Metric)?.metric is LinkMetric.BadTick }
        assertEquals(secs(6, 9, 12, 15, 18, 21), badTickTimes.map { it.first })
        assertEquals(listOf(LinkOutput.Probe(L, NATIVE_PROBE)), sim.outputs<LinkOutput.Probe>())
        assertEquals(listOf(Ready to Probing, Probing to Ready), sim.transitions().drop(3))
        assertTrue(sim.outputs<LinkOutput.Reconnect>().isEmpty())
        assertTrue(sim.outputs<LinkOutput.Disconnect>().isEmpty())
        val abandoned = FrameOutcome.Failed(WriteStatus.Failed(null, Outbox.ACK_ABANDONED))
        assertEquals(abandoned, sim.outcome(content), "the wedged ack no longer holds the queue")
    }

    @Test
    fun aGoodTickResetsTheCount() {
        val sim = wedged()
        sim.advance(13.seconds)
        sim.feed(LinkInput.Ack(L, 9))
        sim.send(ackKey = 10)
        sim.advance(6.seconds)
        assertEquals(listOf(1, 2, 3, 1), sim.metrics<LinkMetric.BadTick>().map { it.consecutive })
    }

    @Test
    fun anUnansweredProbeDisconnectsAndReconnects() {
        val sim = wedged(ackProbes = false)
        val content = sim.sent.single().token
        sim.advance(25.seconds)
        assertEquals(secs(21), sim.timesOf<LinkOutput.Probe>())
        assertEquals(secs(24), sim.timesOf<LinkOutput.Disconnect>())
        assertEquals(secs(24), sim.timesOf<LinkOutput.Reconnect>())
        assertEquals(RecoveryCause.ProbeFailed, sim.outputs<LinkOutput.Reconnect>().single().cause)
        assertEquals(FrameOutcome.LinkLost, sim.outcome(content))
        assertEquals(
            listOf(
                Ready to Probing,
                Probing to Recovering,
                Recovering to Connecting,
                Connecting to Negotiating,
                Negotiating to Ready,
            ),
            sim.transitions().drop(3),
        )
    }

    @Test
    fun withoutAProbeForTheModeBadTicksNeverTearDown() {
        val sim = wedged(Sim(probe = ProbePlan(emptyMap())))
        sim.advance(60.seconds)
        assertTrue(sim.metrics<LinkMetric.BadTick>().size >= 6)
        assertTrue(sim.outputs<LinkOutput.Probe>().isEmpty())
        assertTrue(sim.outputs<LinkOutput.Reconnect>().isEmpty())
        assertEquals(Ready, sim.state())
    }

    @Test
    fun recoveriesAreAtLeastTenSecondsApart() {
        val sim = Sim()
        sim.start()
        sim.advance(30.seconds)
        sim.lose()
        sim.advance(3.seconds)
        sim.lose()
        assertEquals(Recovering, sim.state())
        sim.lose() // a second loss report while recovering changes nothing
        sim.advance(10.seconds)
        assertEquals(secs(30, 40), sim.timesOf<LinkOutput.Reconnect>())
        assertEquals(listOf(0.seconds, 7.seconds), sim.metrics<LinkMetric.Reconnected>().map { it.downtime })
        assertEquals(Ready, sim.state())
    }

    @Test
    fun reconnectRevivesWithTheModesStepsInsteadOfATeardown() {
        val sim = Sim(revivePolicy)
        sim.start()
        sim.advance(30.seconds)
        sim.lose()
        sim.feed(LinkInput.ModeChanged(LinkMode.Hub))
        sim.advance(10.seconds)
        sim.lose()
        assertEquals(listOf(listOf(auth), native, hub), sim.outputs<LinkOutput.Revive>().map { it.steps })
        assertTrue(sim.outputs<LinkOutput.Disconnect>().isEmpty(), "the link is revived, never torn down")
        assertTrue(sim.transitions().none { it.second == LinkState.Idle })
        assertEquals(Ready, sim.state())
    }

    @Test
    fun aFailedReviveRecoversRateLimited() {
        val sim = Sim(revivePolicy.copy(initSteps = emptyList()))
        sim.start()
        sim.advance(30.seconds)
        sim.reviveFailures[L] = ArrayDeque(listOf(native.first()))
        sim.lose()
        assertEquals(Recovering, sim.state())
        sim.advance(10.seconds)
        assertEquals(secs(30, 40), sim.timesOf<LinkOutput.Reconnect>())
        assertEquals(
            listOf(RecoveryCause.LinkLost, RecoveryCause.ReviveFailed),
            sim.outputs<LinkOutput.Reconnect>().map { it.cause },
        )
        assertEquals(secs(30), sim.timesOf<LinkOutput.Disconnect>())
        assertEquals(Ready, sim.state())
    }

    @Test
    fun aFailedInitIsAnError() {
        val sim = Sim(revivePolicy)
        sim.reviveFailures[L] = ArrayDeque(listOf(auth))
        sim.start()
        assertEquals(LinkState.Error, sim.state())
        assertEquals(1, sim.outputs<LinkOutput.Disconnect>().size)
        sim.advance(60.seconds)
        assertTrue(sim.outputs<LinkOutput.Reconnect>().isEmpty())
    }

    @Test
    fun onlyInitFramesFlowWhileReviving() {
        val sim = Sim(revivePolicy)
        sim.answerRevive = false
        sim.start()
        assertEquals(Reviving, sim.state())
        val content = sim.send()
        val init = sim.send(purpose = FramePurpose.Init)
        assertTrue(sim.writes(content).isEmpty())
        assertEquals(1, sim.writes(init).size)
        sim.feed(LinkInput.ReviveDone(L, null))
        assertEquals(Ready, sim.state())
        assertEquals(1, sim.writes(content).size)
    }

    @Test
    fun linkLossWhileProbingLeavesNothingStuck() {
        // g2cc fix 16: its `recovering` flag could stay set after a disconnect during recovery.
        val sim = wedged(ackProbes = false)
        sim.advance(21.seconds)
        assertEquals(Probing, sim.state())
        sim.lose()
        assertEquals(Ready, sim.state())
        sim.send(ackKey = 10)
        sim.advance(22.seconds)
        assertEquals(secs(21, 42), sim.timesOf<LinkOutput.Probe>())
        assertEquals(Probing, sim.state())
    }
}
