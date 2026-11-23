package net.prototux.nothingeven.core.device

import kotlin.time.Instant

/** One message on a glasses link, as the driver sent or received it (the opt-in frame trace). */
class TracedFrame(
    val at: Instant,
    val lens: Lens,
    val outgoing: Boolean,
    /** Service id (G2: AA header byte 6) and flags (byte 7). */
    val sid: Int,
    val flags: Int,
    /** The protobuf msgId (f2) when there is one; null for binary services and frames without it. */
    val msgId: Int?,
    /** The message payload as on the wire, after AA reassembly. */
    val raw: ByteArray,
) {
    override fun toString(): String = "TracedFrame($at, $lens, ${if (outgoing) "out" else "in"}, sid=$sid, ${raw.size} B)"
}

/**
 * Where a driver hands every frame while the user turned the trace on (Settings > Console). Off by default:
 * frames carry what the glasses show (notifications, transcripts). [record] must return at once.
 */
interface FrameTrace {
    val enabled: Boolean

    fun record(frame: TracedFrame)
}
