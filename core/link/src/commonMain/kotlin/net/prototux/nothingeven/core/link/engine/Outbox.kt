package net.prototux.nothingeven.core.link.engine

import net.prototux.nothingeven.core.link.FrameOutcome
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.FrameToken
import net.prototux.nothingeven.core.link.LinkId
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkOutput
import net.prototux.nothingeven.core.link.LinkPolicy
import net.prototux.nothingeven.core.link.OutFrame
import net.prototux.nothingeven.core.link.WriteStatus
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * One link's outgoing frames (g2cc fixes 6, 7): one ATT write outstanding at a time, [LinkPolicy.packetGap]
 * between writes, [LinkPolicy.frameGap] between frames, and a Content or Init frame held until the previous
 * one's [OutFrame.ackKey] is acked. The wait has no timeout: the feature cancels it ([cancel]) or the watchdog
 * resolves it ([abandonAcksIssuedBefore]).
 *
 * Heartbeat and probe frames never wait on that gate: the watchdog needs them to flow while content waits on
 * a wedged ack (fix 12). A queued probe goes before everything else.
 */
internal class Outbox(private val link: LinkId, private val policy: LinkPolicy) {
    private val queue = ArrayList<OutFrame>()
    private val awaiting = ArrayList<Awaiting>()
    private var writer: Writer? = null
    private var nextWriteAt: Instant? = null
    private var nextFrameAt: Instant? = null

    /**
     * Issue time of the oldest frame cancelled while waiting for its ack, until any ack arrives. On the G2 every
     * acked request has a timeout whose expiry cancels it, so without this a dead slot never looks wedged
     * (fix 12). A cancel by the feature itself counts too; it costs at most one answered probe.
     */
    private var unansweredSince: Instant? = null

    private class Writer(val frame: OutFrame, startedAt: Instant) {
        var next = 0
        var busy = false
        var cancelled = false
        var lastIssuedAt: Instant = startedAt
        var earlyAckAt: Instant? = null
        val issuedAll: Boolean get() = next == frame.packets.size
    }

    private class Awaiting(val frame: OutFrame, val issuedAt: Instant)

    fun enqueue(frame: OutFrame) {
        queue += frame
    }

    /** Issues the next write if one is allowed now; at most one write is ever outstanding. */
    fun pump(now: Instant, mtu: Int, allows: (FramePurpose) -> Boolean, out: MutableList<LinkOutput>) {
        while (true) {
            val w = writer
            if (w != null) {
                if (!w.busy && !w.issuedAll && !before(now, nextWriteAt)) issue(w, now, out)
                return
            }
            if (before(now, nextFrameAt)) return
            val frame = candidate(allows) ?: return
            queue.remove(frame)
            val tooLong = oversized(frame, mtu)
            if (tooLong == null) {
                writer = Writer(frame, now)
            } else {
                out += LinkOutput.Metric(LinkMetric.WriteFailed(link, tooLong))
                out += LinkOutput.FrameDone(frame.token, FrameOutcome.Failed(tooLong))
            }
        }
    }

    fun onWriteDone(token: FrameToken, packet: Int, status: WriteStatus, now: Instant, out: MutableList<LinkOutput>) {
        val w = writer ?: return
        if (!w.busy || w.frame.token != token || packet != w.next - 1) return
        w.busy = false
        if (w.cancelled) {
            writer = null
            return
        }
        if (status != WriteStatus.Ok) {
            // Reported on the frame only; the link state is not touched (fix 5).
            writer = null
            out += LinkOutput.Metric(LinkMetric.WriteFailed(link, status))
            out += LinkOutput.FrameDone(w.frame.token, FrameOutcome.Failed(status))
            nextFrameAt = now + policy.frameGap
            return
        }
        if (!w.issuedAll) return
        writer = null
        val early = w.earlyAckAt
        when {
            w.frame.ackKey == null -> {
                out += LinkOutput.FrameDone(w.frame.token, FrameOutcome.Written)
                nextFrameAt = now + policy.frameGap
            }
            early != null -> {
                acked(w.frame, early - w.lastIssuedAt, out)
                nextFrameAt = now + policy.frameGap
            }
            else -> {
                awaiting += Awaiting(w.frame, w.lastIssuedAt)
                if (!w.frame.gates) nextFrameAt = now + policy.frameGap
            }
        }
    }

    /**
     * Matches [key] against the oldest frame waiting for it, or against the frame being written when the ack
     * overtakes its last write confirmation. Returns that frame, or null after counting an unmatched ack.
     */
    fun onAck(key: Int, now: Instant, out: MutableList<LinkOutput>): OutFrame? {
        val i = awaiting.indexOfFirst { it.frame.ackKey == key }
        if (i >= 0) {
            unansweredSince = null
            val a = awaiting.removeAt(i)
            acked(a.frame, now - a.issuedAt, out)
            if (a.frame.gates) nextFrameAt = now + policy.frameGap
            return a.frame
        }
        val w = writer
        if (w != null && !w.cancelled && w.issuedAll && w.earlyAckAt == null && w.frame.ackKey == key) {
            unansweredSince = null
            w.earlyAckAt = now
            return w.frame
        }
        out += LinkOutput.Metric(LinkMetric.UnmatchedAck(link, key))
        return null
    }

    fun cancel(group: String, out: MutableList<LinkOutput>) {
        for (a in awaiting.extract { it.frame.group == group }) {
            unansweredSince = listOfNotNull(unansweredSince, a.issuedAt).minOrNull()
            out += done(a.frame, FrameOutcome.Cancelled)
        }
        val w = writer
        if (w != null && !w.cancelled && w.frame.group == group) {
            out += done(w.frame, FrameOutcome.Cancelled)
            // A write still outstanding keeps the slot until its confirmation arrives (one write at a time).
            if (w.busy) w.cancelled = true else writer = null
        }
        queue.extract { it.group == group }.forEach { out += done(it, FrameOutcome.Cancelled) }
    }

    /** Ends every frame, oldest first, with [outcome] and forgets the pacing (the link is gone). */
    fun flush(outcome: FrameOutcome, out: MutableList<LinkOutput>) {
        awaiting.forEach { out += done(it.frame, outcome) }
        writer?.takeUnless { it.cancelled }?.let { out += done(it.frame, outcome) }
        queue.forEach { out += done(it, outcome) }
        awaiting.clear()
        queue.clear()
        writer = null
        nextWriteAt = null
        nextFrameAt = null
        unansweredSince = null
    }

    /** After a probe proved the link alive, acks still missing from before it are lost: release them. */
    fun abandonAcksIssuedBefore(t: Instant, out: MutableList<LinkOutput>) {
        awaiting.extract { it.issuedAt < t }.forEach { out += done(it.frame, ACK_ABANDONED_OUTCOME) }
        if (unansweredSince?.let { it < t } == true) unansweredSince = null
    }

    /** Issue time of the oldest write or ack still outstanding or given up unanswered: what the watchdog measures. */
    fun oldestOutstandingAt(): Instant? {
        val writing = writer?.takeIf { it.busy && !it.cancelled }?.lastIssuedAt
        return listOfNotNull(writing, awaiting.minOfOrNull { it.issuedAt }, unansweredSince).minOrNull()
    }

    /** When [pump] can make progress by time alone; null when it waits on an input. */
    fun nextDeadline(allows: (FramePurpose) -> Boolean): Instant? {
        val w = writer
        if (w != null) return if (!w.busy && !w.issuedAll) nextWriteAt else null
        return if (candidate(allows) != null) nextFrameAt else null
    }

    private fun candidate(allows: (FramePurpose) -> Boolean): OutFrame? {
        val gated = awaiting.any { it.frame.gates }
        return queue.firstOrNull { it.purpose == FramePurpose.Probe && allows(it.purpose) }
            ?: queue.firstOrNull { allows(it.purpose) && !(gated && it.gates) }
    }

    private fun issue(w: Writer, now: Instant, out: MutableList<LinkOutput>) {
        val i = w.next
        out += LinkOutput.WriteFrame(link, w.frame.token, i, w.frame.ch, w.frame.packets[i], w.frame.mode)
        w.next = i + 1
        w.busy = true
        w.lastIssuedAt = now
        nextWriteAt = now + policy.packetGap
    }

    private fun acked(frame: OutFrame, latency: Duration, out: MutableList<LinkOutput>) {
        out += LinkOutput.Metric(LinkMetric.AckLatency(link, latency))
        out += done(frame, FrameOutcome.Acked(latency))
    }

    private fun done(frame: OutFrame, outcome: FrameOutcome) = LinkOutput.FrameDone(frame.token, outcome)

    private fun oversized(frame: OutFrame, mtu: Int): WriteStatus.TooLong? {
        val max = mtu - ATT_WRITE_OVERHEAD
        return frame.packets.firstOrNull { it.size > max }?.let { WriteStatus.TooLong(it.size, max) }
    }

    companion object {
        /** ATT write opcode (1 B) + handle (2 B): a single write carries at most MTU - 3 bytes. */
        const val ATT_WRITE_OVERHEAD = 3

        /** [WriteStatus.Failed.detail] of a frame whose ack never came although a later probe was acked. */
        const val ACK_ABANDONED = "no ack; a later probe was acked"

        private val ACK_ABANDONED_OUTCOME = FrameOutcome.Failed(WriteStatus.Failed(null, ACK_ABANDONED))
    }
}

/** Content and Init frames are ordered by acks; heartbeats and probes are not (see [Outbox]). */
private val OutFrame.gates: Boolean
    get() = purpose == FramePurpose.Content || purpose == FramePurpose.Init

private fun before(now: Instant, t: Instant?): Boolean = t != null && now < t

private fun <T> MutableList<T>.extract(predicate: (T) -> Boolean): List<T> {
    val hit = filter(predicate)
    if (hit.isNotEmpty()) removeAll(predicate)
    return hit
}
