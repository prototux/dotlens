package net.prototux.nothingeven.core.link

import kotlin.time.Duration

enum class FramePurpose { Content, Heartbeat, Probe, Init }

/**
 * One application message, already split by the driver into ATT-sized [packets].
 * The next frame on the same link waits for [ackKey] to be acked (fix 7); null means no ack is expected.
 * [group] lets a feature cancel everything it queued (e.g. an image push) with [LinkInput.Cancel].
 */
class OutFrame(
    val token: FrameToken,
    val link: LinkId,
    val ch: CharId,
    val packets: List<ByteArray>,
    val mode: WriteMode = WriteMode.WithoutResponse,
    val ackKey: Int? = null,
    val group: String? = null,
    val purpose: FramePurpose = FramePurpose.Content,
) {
    init {
        require(packets.isNotEmpty()) { "frame $token has no packets" }
    }

    override fun toString(): String =
        "OutFrame($token, $link, ${packets.size} pkt, ack=$ackKey, group=$group, $purpose)"
}

sealed interface FrameOutcome {
    /** All packets written and no ack was expected. */
    data object Written : FrameOutcome
    data class Acked(val latency: Duration) : FrameOutcome
    data class Failed(val status: WriteStatus) : FrameOutcome
    data object Cancelled : FrameOutcome
    /**
     * Every packet was written but the ack never came, and a probe issued later was acked: the link is alive, so
     * this ack is taken as lost rather than late (a probe proves liveness, not delivery of older frames).
     */
    data object AckLost : FrameOutcome
    /** The link dropped before the frame completed; the driver decides whether to resend after revive. */
    data object LinkLost : FrameOutcome
}
