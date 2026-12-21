package net.prototux.dotlens.core.link.engine

import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.core.link.HeartbeatBeat
import net.prototux.dotlens.core.link.HeartbeatKind
import net.prototux.dotlens.core.link.HeartbeatPlan
import net.prototux.dotlens.core.link.LinkMetric
import net.prototux.dotlens.core.link.LinkOutput
import net.prototux.dotlens.core.link.LinkState.Probing
import net.prototux.dotlens.core.link.LinkState.Ready
import net.prototux.dotlens.core.link.LinkState.Recovering
import net.prototux.dotlens.core.link.RecoveryCause
import net.prototux.dotlens.core.link.WriteStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Hardware test 1 (G2 fw 2.4.0.24): the left lens answers on the right link, so an ack watchdog on the left tore
 * it down every 25 s through a probe the driver could not even build (I110).
 */
class UnwatchedLinkTest {
    private val sync = HeartbeatKind("sync")

    /** Ready at T0 with one frame (ack key 9) whose ack never comes, as the left time sync was. */
    private fun wedged(sim: Sim) = sim.apply {
        start()
        autoAck = { false }
        send(ackKey = 9)
    }

    @Test
    fun withoutAProbeFrameTheLinkNeverEntersProbingAndNeverRecovers() {
        val sim = wedged(Sim().apply { probeFrames = { false } })
        sim.advance(60.seconds)
        assertTrue(sim.outputs<LinkOutput.Probe>().isNotEmpty(), "the engine still asks")
        assertTrue(Ready to Probing !in sim.transitions(), "no probe was sent, so there is none to wait for")
        assertTrue(sim.outputs<LinkOutput.Reconnect>().isEmpty())
        assertEquals(Ready, sim.state())
        // Bad ticks count from zero again after each unanswerable request.
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 1), sim.metrics<LinkMetric.BadTick>().map { it.consecutive }.take(7))
    }

    @Test
    fun aHostThatStaysSilentAboutAMissingProbeIsTreatedTheSame() {
        val sim = wedged(Sim().apply { probeFrames = { false }; reportNoProbe = false })
        sim.advance(60.seconds)
        assertTrue(Ready to Probing !in sim.transitions())
        assertTrue(sim.outputs<LinkOutput.Reconnect>().isEmpty())
        assertEquals(Ready, sim.state())
    }

    @Test
    fun anUnwatchedLinkCountsNoBadTicksAndIsNeverProbed() {
        val sim = wedged(Sim(probe = testProbe().copy(unwatched = setOf(L))))
        sim.advance(120.seconds)
        assertTrue(sim.metrics<LinkMetric.BadTick>().isEmpty())
        assertTrue(sim.outputs<LinkOutput.Probe>().isEmpty())
        assertEquals(Ready, sim.state())
    }

    @Test
    fun theOtherLinkKeepsItsWatchdog() {
        val sim = Sim(probe = testProbe().copy(unwatched = setOf(L)))
        sim.start(listOf(L, R))
        sim.autoAck = { it.purpose == FramePurpose.Probe }
        sim.send(link = R, ackKey = 9)
        sim.advance(22.seconds)
        assertEquals(listOf(LinkOutput.Probe(R, NATIVE_PROBE)), sim.outputs<LinkOutput.Probe>())
        assertTrue(sim.metrics<LinkMetric.BadTick>().all { it.link == R })
    }

    @Test
    fun writesThatKeepFailingRecoverAWatchedLink() {
        val beats = HeartbeatPlan(listOf(HeartbeatBeat(sync, L, 5.seconds)))
        val sim = Sim(heartbeat = beats)
        sim.start()
        sim.writeStatus = { WriteStatus.Failed(null, "busy") }
        sim.advance(30.seconds)
        assertTrue(Ready to Probing in sim.transitions(), "the probe decides, not the failed writes (fix 5)")
        assertTrue(Probing to Recovering in sim.transitions())
    }

    @Test
    fun oneFailedWriteAmongGoodOnesIsForgotten() {
        val beats = HeartbeatPlan(listOf(HeartbeatBeat(sync, L, 5.seconds)))
        val sim = Sim(heartbeat = beats)
        sim.start()
        var writes = 0
        sim.writeStatus = { if (writes++ == 0) WriteStatus.Failed(133, "once") else WriteStatus.Ok }
        sim.advance(60.seconds)
        assertTrue(sim.outputs<LinkOutput.Probe>().isEmpty())
        assertEquals(Ready, sim.state())
    }

    @Test
    fun aFailedHeartbeatWriteRecoversAnUnwatchedLinkOnly() {
        val beats = HeartbeatPlan(listOf(HeartbeatBeat(sync, L, 15.seconds), HeartbeatBeat(sync, R, 15.seconds)))
        val sim = Sim(heartbeat = beats, probe = testProbe().copy(unwatched = setOf(L)))
        sim.start(listOf(L, R))
        sim.writeStatus = { w -> if (sim.sent.first { it.token == w.token }.purpose == FramePurpose.Heartbeat) WriteStatus.NotConnected else WriteStatus.Ok }
        sim.advance(16.seconds)
        val recovery = sim.outputs<LinkOutput.StateChanged>().filter { it.to == Recovering }
        assertTrue(recovery.isNotEmpty())
        assertEquals(setOf(L), recovery.map { it.link }.toSet(), "fix 5 still holds on the watched link")
        assertTrue(recovery.all { it.reason!!.startsWith("heartbeat write failed") })
        assertTrue(sim.metrics<LinkMetric.Recovery>().all { it.cause == RecoveryCause.ProbeFailed })
        assertEquals(Ready, sim.state(R))
    }
}
