package net.prototux.nothingeven.core.link

import kotlin.time.Duration

enum class RecoveryCause { LinkLost, ProbeFailed, ReviveFailed, ConnectFailed }

/** What the engine asks the host to do. The host executes and reports back through [LinkInput]. */
sealed interface LinkOutput {
    data class Connect(val link: LinkId, val addr: BdAddr, val opts: ConnectOpts) : LinkOutput

    /** A recovery connect to the cached address, after the rate limit (fixes 13, 14). */
    data class Reconnect(val link: LinkId, val addr: BdAddr, val opts: ConnectOpts, val cause: RecoveryCause) :
        LinkOutput

    data class RequestMtu(val link: LinkId, val mtu: Int) : LinkOutput

    data class Tune(val link: LinkId, val priority: ConnPriority, val phy: PhyPref) : LinkOutput

    data class Disconnect(val link: LinkId) : LinkOutput

    /** One ATT write: packet [packet] of frame [token]. */
    class WriteFrame(
        val link: LinkId,
        val token: FrameToken,
        val packet: Int,
        val ch: CharId,
        val bytes: ByteArray,
        val mode: WriteMode,
    ) : LinkOutput {
        override fun equals(other: Any?): Boolean =
            other is WriteFrame && other.link == link && other.token == token && other.packet == packet &&
                other.ch == ch && other.mode == mode && other.bytes.contentEquals(bytes)

        override fun hashCode(): Int = (31 * token.hashCode() + packet) * 31 + bytes.contentHashCode()
        override fun toString(): String = "WriteFrame($link, $token#$packet, ${bytes.size} B)"
    }

    /** Build a heartbeat frame of [kind] and [LinkInput.Send] it. */
    data class Heartbeat(val link: LinkId, val kind: HeartbeatKind) : LinkOutput

    /**
     * Build an acked, side-effect-free probe frame (purpose [FramePurpose.Probe]) and send it (fix 12), or answer
     * [LinkInput.ProbeUnavailable]. The link enters Probing when the frame arrives, not before.
     */
    data class Probe(val link: LinkId, val kind: ProbeKind) : LinkOutput

    /** Run [steps] in order, stop at the first failure, answer with [LinkInput.ReviveDone] (fixes 10, 15). */
    data class Revive(val link: LinkId, val steps: List<ReviveStep>) : LinkOutput

    data class FrameDone(val token: FrameToken, val outcome: FrameOutcome) : LinkOutput

    data class Metric(val metric: LinkMetric) : LinkOutput

    data class StateChanged(val link: LinkId, val from: LinkState, val to: LinkState, val reason: String? = null) :
        LinkOutput
}

sealed interface LinkMetric {
    val link: LinkId

    data class MtuNegotiated(override val link: LinkId, val mtu: Int) : LinkMetric
    data class PhyObserved(override val link: LinkId, val tx: Phy, val rx: Phy) : LinkMetric
    data class AckLatency(override val link: LinkId, val latency: Duration) : LinkMetric
    data class UnmatchedAck(override val link: LinkId, val key: Int) : LinkMetric
    data class WriteFailed(override val link: LinkId, val status: WriteStatus) : LinkMetric
    data class BadTick(override val link: LinkId, val consecutive: Int) : LinkMetric
    data class Recovery(override val link: LinkId, val cause: RecoveryCause) : LinkMetric
    data class Reconnected(override val link: LinkId, val downtime: Duration) : LinkMetric
}
