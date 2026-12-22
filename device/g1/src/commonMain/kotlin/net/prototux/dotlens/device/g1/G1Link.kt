package net.prototux.dotlens.device.g1

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.link.ConnectOpts
import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.core.link.FrameToken
import net.prototux.dotlens.core.link.GattEvent
import net.prototux.dotlens.core.link.HeartbeatBeat
import net.prototux.dotlens.core.link.HeartbeatKind
import net.prototux.dotlens.core.link.HeartbeatPlan
import net.prototux.dotlens.core.link.LinkId
import net.prototux.dotlens.core.link.LinkMode
import net.prototux.dotlens.core.link.LinkPolicy
import net.prototux.dotlens.core.link.PhyPref
import net.prototux.dotlens.core.link.ProbeKind
import net.prototux.dotlens.core.link.ProbePlan
import net.prototux.dotlens.core.link.ReviveStep
import net.prototux.dotlens.core.link.host.Encoded
import net.prototux.dotlens.core.link.host.LinkCodec
import net.prototux.dotlens.core.link.host.LinkRequest

/** The two arms. Unlike the G2's lenses they are equals: each has to be told what to show. */
object G1Links {
    val LEFT = LinkId("L")
    val RIGHT = LinkId("R")

    fun id(lens: Lens): LinkId = if (lens == Lens.Left) LEFT else RIGHT
    fun lens(id: LinkId): Lens = if (id == LEFT) Lens.Left else Lens.Right
}

object G1Steps {
    val INIT = ReviveStep("init")
    val WHITELIST = ReviveStep("whitelist")
    val MIC = ReviveStep("mic")
}

/** The G1 values for the generic link engine. Unverified on hardware. */
object G1LinkConfig {
    val HEARTBEAT = HeartbeatKind("g1.heartbeat")
    val PROBE = ProbeKind("g1.heartbeat")

    /** An arm hangs up after 30 s without a frame from the phone. */
    private val PERIOD = 8.seconds
    private val STAGGER = 1.seconds

    val policy = LinkPolicy(
        connect = ConnectOpts(notify = setOf(G1Gatt.NOTIFY)),
        // Never 498: the firmware takes that for the start of an update.
        requestMtu = 251,
        // The largest message is 202 B of audio, plus the 3-byte ATT header.
        minMtu = 205,
        phy = PhyPref.Le1M,
        packetGap = 5.milliseconds,
        initSteps = listOf(G1Steps.INIT, G1Steps.WHITELIST),
        reviveSteps = mapOf(LinkMode.Native to listOf(G1Steps.INIT, G1Steps.WHITELIST, G1Steps.MIC)),
    )

    val heartbeat = HeartbeatPlan(
        listOf(HeartbeatBeat(HEARTBEAT, G1Links.LEFT, PERIOD), HeartbeatBeat(HEARTBEAT, G1Links.RIGHT, PERIOD, offset = STAGGER)),
    )

    val probe = ProbePlan(mapOf(LinkMode.Native to PROBE))
}

/** One packet for one arm. [acked]: the arm answers with the same command byte. */
class G1Request(
    val lens: Lens,
    val bytes: ByteArray,
    val acked: Boolean = true,
    override val timeout: Duration? = null,
    override val purpose: FramePurpose = FramePurpose.Content,
) : LinkRequest {
    override val timeoutFromWrite: Boolean get() = true
    val command: Int get() = bytes[0].toInt() and 0xFF

    /** Never the content: it may be a message or an answer. */
    override fun toString(): String = "G1Request($lens, 0x${command.toString(16)}, ${bytes.size} B)"
}

class G1Inbound(val lens: Lens, val bytes: ByteArray) {
    val command: Int get() = this[0]
    operator fun get(i: Int): Int = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
}

/** Requests are already packets; [G1Replies.key] pairs a reply with its request. */
internal class G1Codec(private val onAudio: (Lens, ByteArray) -> Unit) : LinkCodec<G1Request, G1Inbound> {
    override fun encode(request: G1Request, token: FrameToken): Encoded =
        Encoded.Frame(G1Links.id(request.lens), G1Gatt.WRITE, listOf(request.bytes), G1Replies.key(request.bytes).takeIf { request.acked })

    override fun decoder(link: LinkId): (GattEvent.Notify) -> G1Inbound? = { event ->
        val lens = G1Links.lens(link)
        when {
            event.ch != G1Gatt.NOTIFY || event.bytes.isEmpty() -> null
            event.bytes[0] == G1Op.AUDIO.toByte() -> null.also { onAudio(lens, event.bytes) }
            else -> G1Inbound(lens, event.bytes)
        }
    }

    override fun replyKey(link: LinkId, inbound: G1Inbound): Int? =
        // The parts of a recording follow each other without being asked for one by one.
        if (inbound.command in UNSOLICITED || (inbound.command == G1Op.NOTES && inbound[4] == RECORDING)) null else G1Replies.key(inbound.bytes)

    private companion object {
        const val RECORDING = 2
        val UNSOLICITED = setOf(G1Op.EVENT, G1Op.LOG, G1Op.NEW_RECORDING)
    }
}
