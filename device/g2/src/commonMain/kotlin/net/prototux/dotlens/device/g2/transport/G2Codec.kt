package net.prototux.dotlens.device.g2.transport

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import net.prototux.dotlens.core.device.FrameTrace
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.TracedFrame
import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.core.link.FrameToken
import net.prototux.dotlens.core.link.GattEvent
import net.prototux.dotlens.core.link.LinkId
import net.prototux.dotlens.core.link.WriteMode
import net.prototux.dotlens.core.link.host.Encoded
import net.prototux.dotlens.core.link.host.LinkCodec
import net.prototux.dotlens.core.link.host.LinkReply
import net.prototux.dotlens.device.g2.frame.AaFrame
import net.prototux.dotlens.device.g2.frame.ByteCounter
import net.prototux.dotlens.device.g2.frame.Reassembler
import net.prototux.dotlens.device.g2.frame.Reassembly
import net.prototux.dotlens.device.g2.link.G2Links
import net.prototux.dotlens.device.g2.protocol.FileService
import net.prototux.dotlens.device.g2.protocol.G2Decoder
import net.prototux.dotlens.device.g2.protocol.G2Gatt
import net.prototux.dotlens.device.g2.protocol.Inbound
import net.prototux.dotlens.device.g2.protocol.ServiceTable

/** The G2 wire for the link host: msgIds, AA framing and fragments, and which reply belongs to which request. */
internal class G2Codec(
    private val clock: Clock,
    /** The opt-in frame trace (Settings > Console); every AA message in and out while it is on. */
    private val trace: FrameTrace?,
    /** One microphone notification (raw LC3, not AA-framed); must return at once. */
    private val onAudio: (Lens, ByteArray) -> Unit,
    private val log: (String) -> Unit,
) : LinkCodec<G2Request, Inbound> {
    private class Sent(val sid: Int, val msgId: Int)

    private val ledger = SentLedger()

    /** Requests still running that carry a msgId. */
    private val sent = HashMap<FrameToken, Sent>()

    /** Quiet echoes per kind since the last summary line (they are expected, so not one log line each). */
    private val echoes = HashMap<EchoKind, Int>()
    private var echoesLoggedAt: Instant? = null

    /**
     * 1..255, wrapping 255 -> 1. A msgId of 0 is omitted by proto3 encoding, so its reply carries no f2 and
     * could never be matched. (The official app wraps 255 -> 0, §3; skipping 0 keeps the one-byte rule.)
     */
    private val msgIds = ByteCounter(start = 1, min = 1)
    private val seq = ByteCounter()

    override fun encode(request: G2Request, token: FrameToken): Encoded {
        val file = isFile(request.sid)
        val msgId = request.fixedMsgId ?: if (file) 0 else msgIds.next()
        val payload = try {
            request.build(msgId)
        } catch (e: IllegalArgumentException) {
            return Encoded.Refused(e.message ?: "invalid request")
        }
        if (payload.size > AaFrame.MAX_PAYLOAD) return Encoded.Refused("message of ${payload.size} B too large")
        val flags = if (file) AaFrame.FLAG_FILE else AaFrame.FLAG_REQUEST
        val packets = AaFrame.encode(request.sid, payload, seq.next(), flags)
        trace(request.lens, outgoing = true, request.sid, flags, msgId.takeIf { !file }, payload)
        val ackKey = when (val r = request.reply) {
            ReplyKey.None -> null
            ReplyKey.MsgId -> key(request.sid, msgId)
            is ReplyKey.FilePhase -> FILE_ACK_BASE + r.phase
        }
        if (!file) {
            sent[token] = Sent(request.sid, msgId)
            ledger.sent(request.sid, msgId, request.lens, writeOnly = ackKey == null, now = clock.now())
        }
        return Encoded.Frame(
            G2Links.id(request.lens),
            if (file) G2Gatt.FILE_WRITE else G2Gatt.MAIN_WRITE,
            packets,
            ackKey,
            if (file) FILE_WRITE_MODE else WriteMode.WithoutResponse,
        )
    }

    override fun decoder(link: LinkId): (GattEvent.Notify) -> Inbound? {
        val lens = lens(link)
        val main = Reassembler()
        val file = Reassembler()
        return decode@{ event ->
            val reassembler = when (event.ch) {
                G2Gatt.AUDIO_NOTIFY -> {
                    onAudio(lens, event.bytes)
                    return@decode null
                }
                G2Gatt.MAIN_NOTIFY -> main
                G2Gatt.FILE_NOTIFY -> file
                else -> return@decode null
            }
            when (val r = reassembler.feed(event.bytes)) {
                is Reassembly.Complete -> G2Decoder.decode(r.message)
                is Reassembly.Corrupt -> null.also { log("[$lens] dropped corrupt frame: ${r.reason}") }
                Reassembly.Pending -> null
            }
        }
    }

    override fun replyKey(link: LinkId, inbound: Inbound): Int? {
        val m = inbound.message
        trace(lens(link), outgoing = false, m.sid, m.flags, inbound.msgId, m.payload)
        return when {
            // File acks are matched whatever their flags: the capture shows `00` but nothing guarantees it.
            isFile(m.sid) -> FileService.parseAck(m.payload)?.let { FILE_ACK_BASE + it.phase }
            m.isNotify -> null
            else -> inbound.msgId?.let { key(m.sid, it) }
        }
    }

    override fun matched(token: FrameToken, inbound: Inbound) {
        sent[token]?.let { ledger.answered(it.sid, it.msgId) }
    }

    /**
     * Unsolicited frames (ring pokes, 09-00 device info) carry f2 from the glasses' own counter (§10, §11) and
     * count as unmatched. An expected reply nothing waits for (see [EchoKind]) does not: a late one is logged
     * each time (a timeout that was too short), the others in one summary line per [ECHO_SUMMARY].
     */
    override fun unmatched(link: LinkId, key: Int, inbound: Inbound): Boolean {
        val msgId = inbound.msgId?.takeIf { key < FILE_ACK_BASE } ?: return false
        val lens = lens(link)
        val sid = inbound.message.sid
        val now = clock.now()
        val kind = ledger.classify(sid, msgId, lens, now) ?: return false
        if (kind == EchoKind.Late) {
            log("[$lens] late reply ${ServiceTable.key(sid)} msgId $msgId, after its request timed out")
            return true
        }
        echoes[kind] = (echoes[kind] ?: 0) + 1
        val last = echoesLoggedAt
        if (last == null || now - last >= ECHO_SUMMARY) {
            echoesLoggedAt = now
            log("replies nothing waits for (expected): ${echoes.entries.joinToString { "${it.key} ${it.value}" }}")
            echoes.clear()
        }
        return true
    }

    override fun finished(token: FrameToken, request: G2Request, reply: LinkReply<Inbound>) {
        val s = sent.remove(token)
        // A caller that left counts like a timeout here: its reply may still come and is then late, not unmatched.
        if (s != null && (reply == LinkReply.TimedOut || reply == LinkReply.Cancelled)) ledger.expired(s.sid, s.msgId)
        if (request.purpose != FramePurpose.Content && (reply is LinkReply.Failed || reply == LinkReply.Cancelled)) {
            log("$request failed: $reply")
        }
    }

    private fun trace(lens: Lens, outgoing: Boolean, sid: Int, flags: Int, msgId: Int?, payload: ByteArray) {
        val t = trace?.takeIf { it.enabled } ?: return
        t.record(TracedFrame(clock.now(), lens, outgoing, sid, flags, msgId, payload))
    }

    private fun lens(link: LinkId): Lens = checkNotNull(G2Links.lens(link)) { "not a G2 link: $link" }

    private fun isFile(sid: Int) = sid == ServiceTable.FILE_CMD || sid == ServiceTable.FILE_DATA

    /** The engine matches acks per link by this key alone, so it carries the service id too. */
    private fun key(sid: Int, msgId: Int): Int = (sid shl 8) or msgId

    private companion object {
        /** File acks are keyed apart from (sid shl 8) or msgId (0..0xFFFF) in the per-link ack space. */
        const val FILE_ACK_BASE = 0x10000

        /** At most one summary line of expected echoes per this interval. */
        val ECHO_SUMMARY: Duration = 60.seconds

        /**
         * Without response, like the main characteristic: G2CC's GATT dump of real glasses lists …7401 as
         * write-without-response only (`EVENHUB_FINDING.md`, `[W]`), and MentraOS writes it that way
         * (`G2.kt`, WRITE_TYPE_NO_RESPONSE). §1.3's "(Write)" is a capture label, not a property dump (I113).
         */
        val FILE_WRITE_MODE = WriteMode.WithoutResponse
    }
}
