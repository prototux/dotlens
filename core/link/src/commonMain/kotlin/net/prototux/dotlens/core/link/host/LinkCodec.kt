package net.prototux.dotlens.core.link.host

import kotlin.time.Duration
import net.prototux.dotlens.core.link.CharId
import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.core.link.FrameToken
import net.prototux.dotlens.core.link.GattEvent
import net.prototux.dotlens.core.link.LinkId
import net.prototux.dotlens.core.link.WriteMode
import net.prototux.dotlens.core.link.WriteStatus

/** What [LinkHost] needs to know about a device module's request to schedule it. */
interface LinkRequest {
    val purpose: FramePurpose

    /** Null waits until the link engine resolves the frame (ack or link loss): the ack-gated model (fix 7). */
    val timeout: Duration?

    /** [timeout] runs from the frame's first write instead of from the submit. */
    val timeoutFromWrite: Boolean
}

/** How a request ended. */
sealed interface LinkReply<out I> {
    /** Written; no reply was expected. */
    data object Written : LinkReply<Nothing>

    class Replied<I>(val inbound: I) : LinkReply<I>

    /** Nothing matched within the request's timeout; the frame was cancelled. */
    data object TimedOut : LinkReply<Nothing>

    data object Cancelled : LinkReply<Nothing>

    /** The codec would not build it. */
    data class Refused(val reason: String) : LinkReply<Nothing>

    /** A write failed, or there is no link ([WriteStatus.NotConnected]). */
    data class Failed(val status: WriteStatus) : LinkReply<Nothing>
}

/** A request as bytes. [ackKey] is what [LinkCodec.replyKey] returns for its reply; null expects none. */
sealed interface Encoded {
    class Frame(
        val link: LinkId,
        val ch: CharId,
        val packets: List<ByteArray>,
        val ackKey: Int?,
        val mode: WriteMode = WriteMode.WithoutResponse,
    ) : Encoded

    data class Refused(val reason: String) : Encoded
}

/**
 * A device's wire format, as [LinkHost] uses it: requests of type [Q] to packets, notifications to messages of
 * type [I], and which message answers which request. Everything but the function [decoder] returns runs on the
 * host's one actor coroutine, so counters and ledgers need no lock.
 */
interface LinkCodec<Q : LinkRequest, I : Any> {
    fun encode(request: Q, token: FrameToken): Encoded

    /**
     * A decoder for one connection-independent stream of [link]'s notifications (it may hold a reassembler);
     * null for a notification that is no complete message, or that the device handles elsewhere (audio).
     */
    fun decoder(link: LinkId): (GattEvent.Notify) -> I?

    /** The [Encoded.Frame.ackKey] this message answers, or null for an unsolicited one. */
    fun replyKey(link: LinkId, inbound: I): Int?

    /** [inbound] answered the request [token]. */
    fun matched(token: FrameToken, inbound: I) {}

    /** No request waits for [key]. True when that was expected, so it is not counted as an unmatched ack. */
    fun unmatched(link: LinkId, key: Int, inbound: I): Boolean = false

    /** The request ended; called once per encoded frame. */
    fun finished(token: FrameToken, request: Q, reply: LinkReply<I>) {}
}
