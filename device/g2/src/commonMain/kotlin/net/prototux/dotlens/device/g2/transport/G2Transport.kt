package net.prototux.dotlens.device.g2.transport

import kotlin.time.Duration
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.core.link.host.LinkRequest
import net.prototux.dotlens.device.g2.protocol.Inbound
import net.prototux.dotlens.device.g2.protocol.ReplyCheck

/** What a request waits for before it counts as done. */
sealed interface ReplyKey {
    /** Fire and forget: done once written. */
    data object None : ReplyKey

    /** A reply on the same service echoing the request's msgId (field 2). */
    data object MsgId : ReplyKey

    /** A file-service `[phase, status]` ack; those carry no transaction id. */
    data class FilePhase(val phase: Int) : ReplyKey
}

/**
 * One application message for the glasses. [build] receives the msgId the transport allocated (or
 * [fixedMsgId]); file-service requests are not protobuf and get 0 without consuming a msgId.
 */
class G2Request(
    val sid: Int,
    val lens: Lens = Lens.Right,
    val reply: ReplyKey = ReplyKey.MsgId,
    /** Null waits until the link engine resolves the frame (ack or link loss): the ack-gated model (fix 7). */
    override val timeout: Duration? = null,
    override val purpose: FramePurpose = FramePurpose.Content,
    /** Reuse the glasses' magic when answering them (dashboard cmd 3, `PROTOCOL_NATIVE.md` §2.5). */
    val fixedMsgId: Int? = null,
    /** [timeout] runs from the frame's first write instead of from the submit (file phases queued behind content). */
    override val timeoutFromWrite: Boolean = false,
    val build: (msgId: Int) -> ByteArray,
) : LinkRequest {
    override fun toString(): String = "G2Request(sid=$sid, $lens, $reply, $purpose)"
}

sealed interface G2Reply {
    /** Written; no reply was expected. */
    data object Written : G2Reply

    class Replied(val inbound: Inbound) : G2Reply

    /** Nothing matched within the request's timeout; the frame was cancelled. */
    data object TimedOut : G2Reply

    data class Failed(val result: PortResult) : G2Reply
}

/** The seam between the G2 logic (ports, init steps) and the link host. Tests use a fake. */
interface G2Transport {
    suspend fun send(request: G2Request): G2Reply
}

/** [PortResult] for a reply: device errors become [PortResult.Rejected], a timeout too. */
fun G2Reply.toPortResult(): PortResult = when (this) {
    G2Reply.Written -> PortResult.Ok
    is G2Reply.Replied -> ReplyCheck.error(inbound)?.let { PortResult.Rejected(it.code, it.detail) } ?: PortResult.Ok
    G2Reply.TimedOut -> PortResult.Rejected(null, "no reply from the glasses")
    is G2Reply.Failed -> result
}

/** Runs [requests] in order and stops at the first that does not succeed. */
suspend fun G2Transport.sendAll(requests: List<G2Request>): PortResult {
    for (r in requests) {
        val result = send(r).toPortResult()
        if (result != PortResult.Ok) return result
    }
    return PortResult.Ok
}
