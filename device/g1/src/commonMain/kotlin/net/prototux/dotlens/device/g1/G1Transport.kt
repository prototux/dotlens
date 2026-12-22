package net.prototux.dotlens.device.g1

import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.core.link.WriteStatus
import net.prototux.dotlens.core.link.host.LinkReply

/**
 * Sends whole messages: part by part, each acked, and to the left arm before the right one. Both need the content:
 * the right arm runs the screens and only tells the left one which part to show.
 */
internal class G1Transport(private val timeout: Duration, private val raw: suspend (G1Request) -> LinkReply<G1Inbound>) {
    /** Two messages with interleaved parts would garble each other. */
    private val lock = Mutex()
    private val counter = MutableStateFlow(1)

    /** One counter for every command; the glasses only echo it. 1 to 254: 0 reads as "gone" in some replies. */
    fun seq(): Int = counter.getAndUpdate { if (it >= LAST_SEQ) 1 else it + 1 }

    /**
     * [rightMayBeSilent]: the right arm answers some screens only once it redraws them, or not at all, so its silence
     * proves nothing.
     */
    suspend fun both(parts: List<ByteArray>, rightMayBeSilent: Boolean = false): PortResult = lock.withLock {
        for (part in parts) {
            val left = send(Lens.Left, part, FramePurpose.Content).toResult()
            if (left != PortResult.Ok) return@withLock left
            val right = send(Lens.Right, part, FramePurpose.Content)
            if (right == LinkReply.TimedOut && rightMayBeSilent) continue
            right.toResult().let { if (it != PortResult.Ok) return@withLock it }
        }
        PortResult.Ok
    }

    suspend fun both(part: ByteArray, rightMayBeSilent: Boolean = false): PortResult = both(listOf(part), rightMayBeSilent)

    suspend fun one(lens: Lens, parts: List<ByteArray>): PortResult = lock.withLock { each(lens, parts, FramePurpose.Content) }
    suspend fun one(lens: Lens, part: ByteArray): PortResult = one(lens, listOf(part))

    /** For revive steps: before the arm is ready, past any message still waiting for that arm. */
    suspend fun revive(lens: Lens, parts: List<ByteArray>): PortResult = each(lens, parts, FramePurpose.Init)

    /** The reply itself, or null; not held up by a message being sent. */
    suspend fun ask(lens: Lens, frame: ByteArray): G1Inbound? =
        (send(lens, frame, FramePurpose.Content) as? LinkReply.Replied)?.inbound

    /** Not waiting for an answer. */
    suspend fun post(lens: Lens, frame: ByteArray): PortResult {
        G1Guard.refusal(frame)?.let { return PortResult.Rejected(null, "not sent: $it") }
        return raw(G1Request(lens, frame, acked = false)).toResult()
    }

    suspend fun postBoth(frame: ByteArray): PortResult {
        val left = post(Lens.Left, frame)
        val right = post(Lens.Right, frame)
        return if (left == PortResult.Ok) right else left
    }

    /** A picture: every part but the last goes out unanswered, or it would take a minute. */
    suspend fun picture(parts: List<ByteArray>): PortResult = lock.withLock {
        for (part in parts.dropLast(1)) postBoth(part).let { if (it != PortResult.Ok) return@withLock it }
        val left = send(Lens.Left, parts.last(), FramePurpose.Content).toResult()
        if (left != PortResult.Ok) left else send(Lens.Right, parts.last(), FramePurpose.Content).toResult()
    }

    private suspend fun each(lens: Lens, parts: List<ByteArray>, purpose: FramePurpose): PortResult {
        for (part in parts) send(lens, part, purpose).toResult().let { if (it != PortResult.Ok) return it }
        return PortResult.Ok
    }

    private suspend fun send(lens: Lens, frame: ByteArray, purpose: FramePurpose): LinkReply<G1Inbound> {
        G1Guard.refusal(frame)?.let { return LinkReply.Refused("not sent: $it") }
        return raw(G1Request(lens, frame, timeout = timeout, purpose = purpose))
    }

    private companion object {
        const val LAST_SEQ = 254
    }
}

private fun LinkReply<G1Inbound>.toResult(): PortResult = when (this) {
    LinkReply.Written -> PortResult.Ok
    is LinkReply.Replied ->
        if (G1Replies.accepted(inbound)) PortResult.Ok else PortResult.Rejected(inbound[1], "refused by the glasses")
    LinkReply.TimedOut -> PortResult.Rejected(null, "no answer from the glasses")
    LinkReply.Cancelled -> PortResult.Cancelled
    is LinkReply.Refused -> PortResult.Rejected(null, reason)
    is LinkReply.Failed -> when (val s = status) {
        WriteStatus.NotConnected -> PortResult.NotConnected
        is WriteStatus.Failed -> PortResult.Rejected(s.code, s.detail)
        else -> PortResult.Rejected(null, s.toString())
    }
}
