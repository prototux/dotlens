package net.prototux.nothingeven.core.link.engine

import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.HeartbeatBeat
import net.prototux.nothingeven.core.link.HeartbeatPlan
import net.prototux.nothingeven.core.link.LinkInput
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkOutput
import net.prototux.nothingeven.core.link.LinkState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Host stalls like the Doze gaps g2cc measured (`delay()` waking 13-28 s late on a 10 s cadence, fix 11).
 * The wake lock is the real fix; the engine must still not turn one late wake-up into a burst or a teardown.
 */
class DozeTest {
    private val gaps = listOf(13, 28, 20, 17, 25).map { it.seconds }

    @Test
    fun aLateHostGetsOneBeatPerGapAndTheGridHolds() {
        val sim = Sim(heartbeat = HeartbeatPlan(listOf(HeartbeatBeat(SYNC, L, 15.seconds))))
        sim.start()
        for (gap in gaps) {
            val beats = sim.stall(gap).count { it is LinkOutput.Heartbeat }
            assertTrue(beats <= 1, "a $gap gap gave $beats beats")
        }
        assertEquals(secs(0, 41, 61, 78, 103), sim.beatTimes(L, SYNC))
        sim.advance(5.seconds)
        assertEquals(secs(105), sim.beatTimes(L, SYNC).drop(5), "the next beat is back on the 15 s grid")
    }

    @Test
    fun aLateHostCountsOneBadTickPerWakeUp() {
        // Counting elapsed time in ticks would reach the threshold of 6 within the first 28 s gap.
        val sim = Sim()
        sim.start()
        sim.autoAck = { false }
        sim.send(ackKey = 9)
        repeat(5) { sim.stall(28.seconds) }
        assertEquals(listOf(1, 2, 3, 4, 5), sim.metrics<LinkMetric.BadTick>().map { it.consecutive })
        assertTrue(sim.outputs<LinkOutput.Probe>().isEmpty())
        assertEquals(LinkState.Ready, sim.state())
    }

    @Test
    fun aProbeOutstandingAcrossAStallGetsAFullWindow() {
        val sim = Sim()
        sim.start()
        sim.autoAck = { false }
        sim.send(ackKey = 9)
        sim.advance(21.seconds)
        assertEquals(LinkState.Probing, sim.state())
        val probe = sim.lastSent(FramePurpose.Probe)

        sim.stall(20.seconds) // wakes at 41 s, 17 s past the probe deadline
        assertEquals(LinkState.Probing, sim.state(), "our own sleep is not the link's fault")
        assertTrue(sim.outputs<LinkOutput.Reconnect>().isEmpty())

        sim.feed(LinkInput.Ack(L, probe.ackKey!!))
        assertEquals(LinkState.Ready, sim.state())
        assertTrue(sim.outputs<LinkOutput.Disconnect>().isEmpty())
    }

    @Test
    fun aProbeStillUnansweredAfterTheExtraWindowRecovers() {
        val sim = Sim()
        sim.start()
        sim.autoAck = { false }
        sim.send(ackKey = 9)
        sim.advance(21.seconds)
        sim.stall(20.seconds)
        sim.advance(3.seconds)
        assertEquals(secs(44), sim.timesOf<LinkOutput.Reconnect>())
    }
}
