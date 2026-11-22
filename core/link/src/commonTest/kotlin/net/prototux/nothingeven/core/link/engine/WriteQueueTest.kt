package net.prototux.nothingeven.core.link.engine

import net.prototux.nothingeven.core.link.FrameOutcome
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.FrameToken
import net.prototux.nothingeven.core.link.LinkId
import net.prototux.nothingeven.core.link.LinkInput
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkOutput
import net.prototux.nothingeven.core.link.LinkPolicy
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.WriteStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** g2cc fixes 5 (write failure is not link loss), 6 (serialized, paced queue) and 7 (ack gate). */
class WriteQueueTest {
    private fun ready(policy: LinkPolicy = testPolicy(), links: List<LinkId> = listOf(L)) = Sim(policy).apply {
        start(links)
        links.forEach { assertEquals(LinkState.Ready, state(it)) }
    }

    @Test
    fun oneWriteIsOutstandingPerLinkAndFramesKeepTheirOrder() {
        val sim = ready()
        sim.holdWrites = true
        val a = sim.send(packets = 3)
        val b = sim.send()
        val order = mutableListOf<Pair<FrameToken, Int>>()
        while (sim.heldWrites.isNotEmpty()) {
            assertEquals(1, sim.heldWrites.size, "one ATT write outstanding at a time")
            val w = sim.heldWrites.first()
            order += w.token to w.packet
            sim.release(w)
        }
        assertEquals(listOf(a to 0, a to 1, a to 2, b to 0), order)
        assertEquals(FrameOutcome.Written, sim.outcome(a))
        assertEquals(FrameOutcome.Written, sim.outcome(b))
    }

    @Test
    fun packetsArePacedAndFramesSpaced() {
        // packetGap also applies across frames; frameGap counts from the end of the previous frame.
        val sim = ready(testPolicy().copy(packetGap = 10.milliseconds, frameGap = 30.milliseconds))
        sim.send(packets = 3)
        sim.send()
        sim.advance(1.seconds)
        assertEquals(secs(0, 0.010, 0.020, 0.050), sim.timesOf<LinkOutput.WriteFrame>())
    }

    @Test
    fun lensQueuesAreIndependent() {
        val sim = ready(links = listOf(L, R))
        sim.holdWrites = true
        sim.send(L)
        sim.send(R)
        assertEquals(setOf(L, R), sim.heldWrites.map { it.link }.toSet())
    }

    @Test
    fun contentWaitsForTheAckOfThePreviousFrameWithoutATimer() {
        val sim = ready()
        sim.autoAck = { false }
        val a = sim.send(ackKey = 7)
        val b = sim.send()
        sim.advance(5.seconds)
        // v1 G2Session.send waited withTimeout for the ack, then let the next message go anyway.
        assertTrue(sim.writes(b).isEmpty())
        sim.feed(LinkInput.Ack(L, 7))
        assertEquals(FrameOutcome.Acked(5.seconds), sim.outcome(a))
        assertEquals(listOf(LinkMetric.AckLatency(L, 5.seconds)), sim.metrics<LinkMetric.AckLatency>())
        assertEquals(1, sim.writes(b).size)
    }

    @Test
    fun anAckOvertakingTheWriteConfirmationStillCompletesTheFrame() {
        val sim = ready()
        sim.holdWrites = true
        sim.autoAck = { false }
        val a = sim.send(ackKey = 5)
        val w = sim.heldWrites.single()
        sim.advance(40.milliseconds)
        sim.feed(LinkInput.Ack(L, 5))
        assertEquals(null, sim.outcome(a))
        sim.release(w)
        assertEquals(FrameOutcome.Acked(40.milliseconds), sim.outcome(a))
    }

    @Test
    fun cancelReleasesQueuedAndAwaitedFramesOfTheGroup() {
        val sim = ready()
        sim.autoAck = { false }
        val a = sim.send(ackKey = 7, group = "img")
        val b = sim.send(group = "img")
        val c = sim.send()
        sim.feed(LinkInput.Cancel("img"))
        assertEquals(FrameOutcome.Cancelled, sim.outcome(a))
        assertEquals(FrameOutcome.Cancelled, sim.outcome(b))
        assertTrue(sim.writes(b).isEmpty())
        assertEquals(FrameOutcome.Written, sim.outcome(c))
        sim.feed(LinkInput.Ack(L, 7))
        assertEquals(listOf(LinkMetric.UnmatchedAck(L, 7)), sim.metrics<LinkMetric.UnmatchedAck>())
    }

    @Test
    fun cancelMidFrameStopsItsPacketsButWaitsForTheOutstandingWrite() {
        val sim = ready()
        sim.holdWrites = true
        val a = sim.send(packets = 3, group = "img")
        val b = sim.send()
        val first = sim.heldWrites.single()
        sim.feed(LinkInput.Cancel("img"))
        assertEquals(FrameOutcome.Cancelled, sim.outcome(a))
        assertEquals(listOf(first), sim.heldWrites, "nothing else is written while a write is outstanding")
        sim.release(first)
        assertEquals(b, sim.heldWrites.single().token)
        assertEquals(1, sim.writes(a).size)
    }

    @Test
    fun heartbeatAndProbeFramesAreNotHeldByTheAckGate() {
        val sim = ready()
        sim.autoAck = { false }
        sim.send(ackKey = 7)
        val content = sim.send()
        val heartbeat = sim.send(ackKey = 8, purpose = FramePurpose.Heartbeat)
        val probe = sim.send(ackKey = 9, purpose = FramePurpose.Probe)
        assertEquals(1, sim.writes(heartbeat).size)
        assertEquals(1, sim.writes(probe).size)
        assertTrue(sim.writes(content).isEmpty())
    }

    @Test
    fun aFailedWriteEndsItsFrameAndNothingElse() {
        // v1 G2Session.kt:317 called forceDrop() on any write exception, tearing down a healthy link.
        val statuses = listOf(
            WriteStatus.Failed(133, "GATT_ERROR"),
            WriteStatus.NotConnected,
            WriteStatus.UnknownCharacteristic(TX),
            WriteStatus.Failed(null, "org.bluez.Error.Failed"),
        )
        for (status in statuses) {
            val sim = ready()
            var failures = 1
            sim.writeStatus = { if (failures-- > 0) status else WriteStatus.Ok }
            val before = sim.log.size
            val a = sim.send()
            val b = sim.send()
            assertEquals(FrameOutcome.Failed(status), sim.outcome(a))
            assertEquals(FrameOutcome.Written, sim.outcome(b))
            assertEquals(LinkState.Ready, sim.state())
            val after = sim.log.drop(before).map { it.second }
            val touched = after.filter { it is LinkOutput.StateChanged || it is LinkOutput.Disconnect }
            assertEquals(emptyList(), touched, "a failed write ($status) must not touch the link")
            assertEquals(listOf(LinkMetric.WriteFailed(L, status)), sim.metrics<LinkMetric.WriteFailed>())
        }
    }

    @Test
    fun aPacketLargerThanTheMtuFailsBeforeAnyWrite() {
        val sim = ready()
        val a = sim.send(size = 245) // MTU 247 carries 244 bytes per write
        assertEquals(FrameOutcome.Failed(WriteStatus.TooLong(245, 244)), sim.outcome(a))
        assertTrue(sim.writes(a).isEmpty())
        assertEquals(LinkState.Ready, sim.state())
    }

    @Test
    fun framesQueueUntilReadyAndFailWithoutAStartedLink() {
        val sim = Sim()
        sim.answerMtu = false
        sim.start()
        val a = sim.send()
        assertTrue(sim.writes(a).isEmpty())
        sim.feed(LinkInput.MtuDone(L, 247))
        assertEquals(FrameOutcome.Written, sim.outcome(a))

        val orphan = sim.send(link = R)
        assertEquals(FrameOutcome.Failed(WriteStatus.NotConnected), sim.outcome(orphan))
    }
}
