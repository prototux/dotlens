package net.prototux.nothingeven.core.link.engine

import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.DisconnectReason
import net.prototux.nothingeven.core.link.FrameOutcome
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.FrameToken
import net.prototux.nothingeven.core.link.GattEvent
import net.prototux.nothingeven.core.link.HeartbeatPlan
import net.prototux.nothingeven.core.link.LinkEngine
import net.prototux.nothingeven.core.link.LinkId
import net.prototux.nothingeven.core.link.LinkInput
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.core.link.LinkOutput
import net.prototux.nothingeven.core.link.LinkPolicy
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.link.OutFrame
import net.prototux.nothingeven.core.link.ProbeKind
import net.prototux.nothingeven.core.link.ProbePlan
import net.prototux.nothingeven.core.link.ReviveStep
import net.prototux.nothingeven.core.link.WriteStatus
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource
import kotlin.uuid.Uuid

val L = LinkId("L")
val R = LinkId("R")
val ADDR = mapOf(L to BdAddr.of("02:00:00:A1:FA:4D"), R to BdAddr.of("02:00:00:B2:CD:50"))
val TX = CharId(
    Uuid.parse("00002760-08c2-11e1-9073-0e8ac72e0000"),
    Uuid.parse("00002760-08c2-11e1-9073-0e8ac72e5401"),
)
val T0: Instant = Instant.fromEpochSeconds(1_800_000_000)
val NATIVE_PROBE = ProbeKind("devInfo")
val HUB_PROBE = ProbeKind("textRepush")

fun secs(vararg s: Number): List<Instant> = s.map { T0 + (it.toDouble() * 1000).roundToLong().milliseconds }

/** G2-like values: request 247 (G2_BLE_PROTOCOL.md §1.2); minMtu is a test value. */
fun testPolicy() = LinkPolicy(connect = ConnectOpts(notify = setOf(TX)), requestMtu = 247, minMtu = 100)

fun testProbe() = ProbePlan(mapOf(LinkMode.Native to NATIVE_PROBE, LinkMode.Hub to HUB_PROBE))

/**
 * A [LinkEngine] driven like the real host would drive it, against a scripted fake radio and driver, on
 * virtual time ([TestTimeSource] behind a [MonotonicClock]). Every output is answered at once unless the
 * script holds it; tests change the script fields before acting.
 */
class Sim(
    policy: LinkPolicy = testPolicy(),
    heartbeat: HeartbeatPlan = HeartbeatPlan.NONE,
    probe: ProbePlan = testProbe(),
) {
    private val time = TestTimeSource()
    private val clock = MonotonicClock(T0, time)
    val engine = LinkEngine(policy, heartbeat, probe)

    /** Every output with the time it was emitted. */
    val log = mutableListOf<Pair<Instant, LinkOutput>>()
    val sent = mutableListOf<OutFrame>()
    private val pending = ArrayDeque<LinkInput>()
    private var nextToken = 1L
    private var nextKey = 1000

    // --- script ---
    val connectResults = mutableMapOf<LinkId, ArrayDeque<ConnectResult>>()
    val mtuResults = mutableMapOf<LinkId, ArrayDeque<Int>>()
    val reviveFailures = mutableMapOf<LinkId, ArrayDeque<ReviveStep>>()
    var writeStatus: (LinkOutput.WriteFrame) -> WriteStatus = { WriteStatus.Ok }
    var autoAck: (OutFrame) -> Boolean = { true }
    var answerConnect = true
    var answerMtu = true
    var answerRevive = true
    var holdWrites = false

    /** Whether the driver has a probe frame for a link; without one it answers ProbeUnavailable if [reportNoProbe]. */
    var probeFrames: (LinkId) -> Boolean = { true }
    var reportNoProbe = true
    val heldWrites = mutableListOf<LinkOutput.WriteFrame>()

    val now: Instant get() = clock.now()

    fun state(link: LinkId = L): LinkState = engine.state(link)

    fun feed(input: LinkInput): List<LinkOutput> {
        pending += input
        return drain()
    }

    fun start(links: List<LinkId> = listOf(L)): List<LinkOutput> =
        feed(LinkInput.Start(links.associateWith { ADDR.getValue(it) }))

    fun lose(link: LinkId = L): List<LinkOutput> =
        feed(LinkInput.Gatt(link, GattEvent.Disconnected(DisconnectReason(8, byLocal = false, "timeout"))))

    /** Queues a frame like a driver would; returns its token. */
    fun send(
        link: LinkId = L,
        packets: Int = 1,
        size: Int = 20,
        ackKey: Int? = null,
        group: String? = null,
        purpose: FramePurpose = FramePurpose.Content,
    ): FrameToken {
        val f = frame(link, purpose, ackKey, group, packets, size)
        feed(LinkInput.Send(f))
        return f.token
    }

    /** Completes a held write as the radio would. */
    fun release(w: LinkOutput.WriteFrame, status: WriteStatus = WriteStatus.Ok): List<LinkOutput> {
        heldWrites.remove(w)
        completeWrite(w, status)
        return drain()
    }

    /** An always-awake host: a Tick at every deadline until [d] has passed. */
    fun advance(d: Duration) {
        val end = now + d
        repeat(MAX_TICKS) {
            val at = engine.nextDeadline()
            if (at == null || at > end) {
                moveTo(end)
                return
            }
            moveTo(at)
            feed(LinkInput.Tick)
        }
        error("engine asked for more than $MAX_TICKS ticks before $end")
    }

    /** A host stall (Doze, g2cc fix 11): nothing runs for [d], then a single Tick. */
    fun stall(d: Duration): List<LinkOutput> {
        time += d
        return feed(LinkInput.Tick)
    }

    inline fun <reified T : LinkOutput> outputs(): List<T> = log.map { it.second }.filterIsInstance<T>()

    inline fun <reified T : LinkOutput> timesOf(): List<Instant> = log.filter { it.second is T }.map { it.first }

    inline fun <reified M : LinkMetric> metrics(): List<M> =
        outputs<LinkOutput.Metric>().map { it.metric }.filterIsInstance<M>()

    fun transitions(link: LinkId = L): List<Pair<LinkState, LinkState>> =
        outputs<LinkOutput.StateChanged>().filter { it.link == link }.map { it.from to it.to }

    fun outcome(token: FrameToken): FrameOutcome? =
        outputs<LinkOutput.FrameDone>().lastOrNull { it.token == token }?.outcome

    fun writes(token: FrameToken): List<LinkOutput.WriteFrame> =
        outputs<LinkOutput.WriteFrame>().filter { it.token == token }

    fun lastSent(purpose: FramePurpose): OutFrame = sent.last { it.purpose == purpose }

    private fun drain(): List<LinkOutput> {
        val start = log.size
        while (pending.isNotEmpty()) {
            val at = now
            val outs = engine.handle(pending.removeFirst(), at)
            outs.forEach { log += at to it }
            outs.forEach(this::react)
        }
        return log.subList(start, log.size).map { it.second }
    }

    private fun react(o: LinkOutput) {
        when (o) {
            is LinkOutput.Connect -> if (answerConnect) pending += LinkInput.ConnectDone(o.link, nextConnect(o.link))
            is LinkOutput.Reconnect -> if (answerConnect) pending += LinkInput.ConnectDone(o.link, nextConnect(o.link))
            is LinkOutput.RequestMtu -> if (answerMtu) {
                pending += LinkInput.MtuDone(o.link, mtuResults[o.link]?.removeFirstOrNull() ?: o.mtu)
            }
            is LinkOutput.WriteFrame -> if (holdWrites) heldWrites += o else completeWrite(o, writeStatus(o))
            is LinkOutput.Heartbeat -> pending += LinkInput.Send(frame(o.link, FramePurpose.Heartbeat, key()))
            is LinkOutput.Probe -> when {
                probeFrames(o.link) -> pending += LinkInput.Send(frame(o.link, FramePurpose.Probe, key()))
                reportNoProbe -> pending += LinkInput.ProbeUnavailable(o.link)
            }
            is LinkOutput.Revive -> if (answerRevive) {
                pending += LinkInput.ReviveDone(o.link, reviveFailures[o.link]?.removeFirstOrNull())
            }
            else -> Unit
        }
    }

    private fun completeWrite(w: LinkOutput.WriteFrame, status: WriteStatus) {
        pending += LinkInput.WriteDone(w.link, w.token, w.packet, status)
        val f = sent.firstOrNull { it.token == w.token } ?: return
        val key = f.ackKey
        if (status == WriteStatus.Ok && w.packet == f.packets.lastIndex && key != null && autoAck(f)) {
            pending += LinkInput.Ack(w.link, key)
        }
    }

    private fun nextConnect(link: LinkId): ConnectResult =
        connectResults[link]?.removeFirstOrNull() ?: ConnectResult.Connected(DEFAULT_MTU)

    private fun key(): Int = nextKey++

    private fun frame(
        link: LinkId,
        purpose: FramePurpose,
        ackKey: Int?,
        group: String? = null,
        packets: Int = 1,
        size: Int = 20,
    ): OutFrame {
        val f = OutFrame(
            token = FrameToken(nextToken++),
            link = link,
            ch = TX,
            packets = List(packets) { i -> ByteArray(size) { i.toByte() } },
            ackKey = ackKey,
            group = group,
            purpose = purpose,
        )
        sent += f
        return f
    }

    private fun moveTo(t: Instant) {
        if (t > now) time += t - now
    }

    companion object {
        const val DEFAULT_MTU = 247
        private const val MAX_TICKS = 100_000
    }
}
