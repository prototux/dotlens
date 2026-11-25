package net.prototux.nothingeven.device.g2.transport

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.FrameTrace
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.TracedFrame
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.FrameOutcome
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.FrameToken
import net.prototux.nothingeven.core.link.GattEvent
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.HeartbeatKind
import net.prototux.nothingeven.core.link.LinkEngine
import net.prototux.nothingeven.core.link.LinkId
import net.prototux.nothingeven.core.link.LinkInput
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.core.link.LinkOutput
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.OutFrame
import net.prototux.nothingeven.core.link.ProbeKind
import net.prototux.nothingeven.core.link.ReviveStep
import net.prototux.nothingeven.core.link.TuneStatus
import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus
import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.frame.ByteCounter
import net.prototux.nothingeven.device.g2.frame.Reassembler
import net.prototux.nothingeven.device.g2.frame.Reassembly
import net.prototux.nothingeven.device.g2.link.G2Links
import net.prototux.nothingeven.device.g2.protocol.FileService
import net.prototux.nothingeven.device.g2.protocol.G2Decoder
import net.prototux.nothingeven.device.g2.protocol.G2Gatt
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.protocol.ServiceTable

/**
 * Hosts the sans-IO [LinkEngine] for the two G2 lenses: executes its outputs against [GattLink]s, feeds
 * results back as inputs, frames requests (msgId, AA seq, fragmentation) and matches replies to them.
 *
 * All engine calls and all request bookkeeping happen in one actor coroutine (the body of [run]); other
 * coroutines only post commands to it, so no locks are needed.
 */
internal class G2Host(
    private val central: BleCentral,
    private val clock: Clock,
    private val engine: LinkEngine,
    private val delegate: Delegate,
    /** Waits for the engine's next deadline; injectable so tests can stretch it like Doze (fix 11). */
    private val sleep: suspend (Duration) -> Unit = { delay(it) },
    /** The opt-in frame trace (Settings > Console); every AA message in and out while it is on. */
    private val trace: FrameTrace? = null,
) : G2Transport {
    interface Delegate {
        /** Every decoded frame, in arrival order, after reply matching. */
        suspend fun onInbound(lens: Lens, inbound: Inbound)
        fun onState(lens: Lens, from: LinkState, to: LinkState, reason: String?)
        fun onMetric(metric: LinkMetric)
        suspend fun revive(lens: Lens, steps: List<ReviveStep>): ReviveStep?
        fun heartbeat(lens: Lens, kind: HeartbeatKind): G2Request?
        fun probe(lens: Lens, kind: ProbeKind): G2Request?
        fun log(message: String)

        /** One microphone notification (`G2Gatt.AUDIO_NOTIFY`, raw LC3, not AA-framed); must return at once. */
        fun onAudio(lens: Lens, bytes: ByteArray) {}
    }

    private sealed interface Cmd {
        class Input(val input: LinkInput) : Cmd
        class Submit(val request: G2Request, val done: CompletableDeferred<G2Reply>, val written: CompletableDeferred<Unit>) : Cmd
        class Received(val lens: Lens, val inbound: Inbound) : Cmd
        class Expire(val done: CompletableDeferred<G2Reply>) : Cmd
    }

    /** Which reply completes a request: (lens, service id or [FILE_CHANNEL], msgId or file phase). */
    private data class Match(val lens: Lens, val channel: Int, val key: Int)

    private class Pending(
        val request: G2Request,
        val done: CompletableDeferred<G2Reply>,
        val match: Match?,
        val group: String?,
        val msgId: Int?,
        /** Completed when the first packet is handed to the radio. */
        val written: CompletableDeferred<Unit>,
    ) {
        var reply: Inbound? = null
        var expired = false
    }

    private val cmds = Channel<Cmd>(Channel.UNLIMITED)
    private val inbound = Channel<Pair<Lens, Inbound>>(Channel.UNLIMITED)
    private val links = HashMap<LinkId, GattLink>()
    private val writers = HashMap<LinkId, Channel<LinkOutput.WriteFrame>>()
    private val controls = HashMap<LinkId, Channel<LinkOutput>>()
    private val pending = HashMap<FrameToken, Pending>()
    private val awaiting = HashMap<Match, FrameToken>()
    private val ledger = SentLedger()

    /** Quiet echoes per kind since the last summary line (they are expected, so not one log line each). */
    private val echoes = HashMap<EchoKind, Int>()
    private var echoesLoggedAt: Instant? = null

    /**
     * 1..255, wrapping 255 -> 1. A msgId of 0 is omitted by proto3 encoding, so its reply carries no f2 and
     * could never be matched. (The official app wraps 255 -> 0, §3; skipping 0 keeps the one-byte rule.)
     */
    private val msgIds = ByteCounter(start = 1, min = 1)
    private val seq = ByteCounter()
    private var nextToken = 1L
    private var timer: Job? = null

    // Written by the actor, read by send() on other coroutines.
    @kotlin.concurrent.Volatile
    private var running = false

    override suspend fun send(request: G2Request): G2Reply {
        if (!running) return G2Reply.Failed(PortResult.NotConnected)
        val done = CompletableDeferred<G2Reply>()
        val written = CompletableDeferred<Unit>()
        cmds.send(Cmd.Submit(request, done, written))
        val timeout = request.timeout ?: return done.await()
        if (request.timeoutFromWrite) {
            // Queue time does not count; a frame that ends without being written (link lost) ends the wait too.
            select {
                written.onAwait {}
                done.onAwait {}
            }
        }
        return withTimeoutOrNull(timeout) { done.await() } ?: run {
            // The engine answers the cancel with FrameDone(Cancelled), which completes [done] as TimedOut.
            cmds.send(Cmd.Expire(done))
            done.await()
        }
    }

    fun setMode(mode: LinkMode) = post(Cmd.Input(LinkInput.ModeChanged(mode)))

    /** Connects to [targets] and serves the links until cancelled. */
    suspend fun run(targets: Map<Lens, BdAddr>) = coroutineScope {
        launch { for ((lens, frame) in inbound) delegate.onInbound(lens, frame) }
        for ((lens, addr) in targets) {
            val id = G2Links.id(lens)
            val link = central.link(addr)
            links[id] = link
            val writes = Channel<LinkOutput.WriteFrame>(Channel.UNLIMITED)
            writers[id] = writes
            // One writer per lens keeps ATT writes in the order the engine emitted them.
            launch { for (w in writes) post(Cmd.Input(LinkInput.WriteDone(id, w.token, w.packet, link.write(w.ch, w.bytes, w.mode)))) }
            // Connect, MTU and disconnect run one at a time per lens, in engine order: a recovery emits Disconnect
            // and Reconnect together, and the reconnect must not start on a link still being torn down.
            val control = Channel<LinkOutput>(Channel.UNLIMITED)
            controls[id] = control
            launch { for (o in control) control(id, link, o) }
            // Subscribe before Start so no Connected event is missed.
            launch(start = CoroutineStart.UNDISPATCHED) { collect(lens, id, link) }
        }
        running = true
        try {
            post(Cmd.Input(LinkInput.Start(targets.mapKeys { G2Links.id(it.key) })))
            for (cmd in cmds) {
                execute(this, handle(cmd))
                reschedule(this)
            }
        } finally {
            running = false
            withContext(NonCancellable) { shutdown() }
        }
    }

    private suspend fun collect(lens: Lens, id: LinkId, link: GattLink) {
        val main = Reassembler()
        val file = Reassembler()
        link.events.collect { event ->
            post(Cmd.Input(LinkInput.Gatt(id, event)))
            if (event !is GattEvent.Notify) return@collect
            if (event.ch == G2Gatt.AUDIO_NOTIFY) return@collect delegate.onAudio(lens, event.bytes)
            val reassembler = when (event.ch) {
                G2Gatt.MAIN_NOTIFY -> main
                G2Gatt.FILE_NOTIFY -> file
                else -> return@collect
            }
            when (val r = reassembler.feed(event.bytes)) {
                is Reassembly.Complete -> post(Cmd.Received(lens, G2Decoder.decode(r.message)))
                is Reassembly.Corrupt -> delegate.log("[$lens] dropped corrupt frame: ${r.reason}")
                Reassembly.Pending -> {}
            }
        }
    }

    private fun handle(cmd: Cmd): List<LinkOutput> {
        val now = clock.now()
        return when (cmd) {
            is Cmd.Input -> engine.handle(cmd.input, now)
            is Cmd.Submit -> submit(cmd.request, cmd.done, cmd.written)
            is Cmd.Received -> received(cmd.lens, cmd.inbound)
            is Cmd.Expire -> {
                val p = pending.values.firstOrNull { it.done === cmd.done } ?: return emptyList()
                p.expired = true
                p.group?.let { engine.handle(LinkInput.Cancel(it), now) } ?: emptyList()
            }
        }
    }

    private fun submit(
        request: G2Request,
        done: CompletableDeferred<G2Reply>,
        written: CompletableDeferred<Unit> = CompletableDeferred(),
    ): List<LinkOutput> {
        if (!running) return done.fail(PortResult.NotConnected)
        val file = request.sid == ServiceTable.FILE_CMD || request.sid == ServiceTable.FILE_DATA
        val msgId = request.fixedMsgId ?: if (file) 0 else msgIds.next()
        val payload = try {
            request.build(msgId)
        } catch (e: IllegalArgumentException) {
            return done.fail(PortResult.Rejected(null, e.message ?: "invalid request"))
        }
        if (payload.size > AaFrame.MAX_PAYLOAD) return done.fail(PortResult.Rejected(null, "message of ${payload.size} B too large"))
        val flags = if (file) AaFrame.FLAG_FILE else AaFrame.FLAG_REQUEST
        val packets = AaFrame.encode(request.sid, payload, seq.next(), flags)
        trace(request.lens, outgoing = true, request.sid, flags, msgId.takeIf { !file }, payload)

        val token = FrameToken(nextToken++)
        val match = when (val r = request.reply) {
            ReplyKey.None -> null
            ReplyKey.MsgId -> Match(request.lens, request.sid, msgId)
            is ReplyKey.FilePhase -> Match(request.lens, FILE_CHANNEL, r.phase)
        }
        match?.let { m ->
            awaiting.put(m, token)?.let { delegate.log("reply key $m reused while frame $it still waits") }
        }
        // A timed request gets its own group so expiry cancels exactly this frame.
        val group = if (request.timeout != null) "timeout-${token.value}" else request.group
        pending[token] = Pending(request, done, match, group, msgId.takeIf { !file }, written)
        if (!file) ledger.sent(request.sid, msgId, request.lens, writeOnly = match == null, now = clock.now())
        val frame = OutFrame(
            token = token,
            link = G2Links.id(request.lens),
            ch = if (file) G2Gatt.FILE_WRITE else G2Gatt.MAIN_WRITE,
            packets = packets,
            mode = if (file) FILE_WRITE_MODE else WriteMode.WithoutResponse,
            ackKey = match?.let { ackKey(it) },
            group = group,
            purpose = request.purpose,
        )
        return engine.handle(LinkInput.Send(frame), clock.now())
    }

    private fun received(lens: Lens, frame: Inbound): List<LinkOutput> {
        inbound.trySend(lens to frame)
        val m = frame.message
        trace(lens, outgoing = false, m.sid, m.flags, frame.msgId, m.payload)
        val match = when {
            // File acks are matched whatever their flags: the capture shows `00` but nothing guarantees it.
            m.sid == ServiceTable.FILE_CMD || m.sid == ServiceTable.FILE_DATA ->
                FileService.parseAck(m.payload)?.let { Match(lens, FILE_CHANNEL, it.phase) }
            m.isNotify -> null
            else -> frame.msgId?.let { Match(lens, m.sid, it) }
        } ?: return emptyList()
        val id = G2Links.id(lens)
        val token = awaiting.remove(match)
        if (token == null) {
            val echo = if (match.channel == FILE_CHANNEL) null else ledger.classify(match.channel, match.key, lens, clock.now())
            // Unsolicited frames (ring pokes, 09-00 device info) carry f2 from the glasses' own counter (§10, §11):
            // acking the engine with it could release an unrelated frame or answer the probe.
            if (echo == null) delegate.onMetric(LinkMetric.UnmatchedAck(id, ackKey(match))) else echoed(lens, match, echo)
            return emptyList()
        }
        if (match.channel != FILE_CHANNEL) ledger.answered(match.channel, match.key)
        pending[token]?.reply = frame
        return engine.handle(LinkInput.Ack(id, ackKey(match)), clock.now())
    }

    private fun trace(lens: Lens, outgoing: Boolean, sid: Int, flags: Int, msgId: Int?, payload: ByteArray) {
        val t = trace?.takeIf { it.enabled } ?: return
        t.record(TracedFrame(clock.now(), lens, outgoing, sid, flags, msgId, payload))
    }

    /**
     * An expected reply nothing waits for (see [EchoKind]): dropped without an UnmatchedAck. A late reply is
     * logged each time (a timeout that was too short); the others in one summary line per [ECHO_SUMMARY].
     */
    private fun echoed(lens: Lens, m: Match, kind: EchoKind) {
        if (kind == EchoKind.Late) {
            delegate.log("[$lens] late reply ${ServiceTable.key(m.channel)} msgId ${m.key}, after its request timed out")
            return
        }
        echoes[kind] = (echoes[kind] ?: 0) + 1
        val now = clock.now()
        val last = echoesLoggedAt
        if (last == null || now - last >= ECHO_SUMMARY) {
            echoesLoggedAt = now
            delegate.log("replies nothing waits for (expected): ${echoes.entries.joinToString { "${it.key} ${it.value}" }}")
            echoes.clear()
        }
    }

    private fun execute(scope: CoroutineScope, outputs: List<LinkOutput>) {
        for (o in outputs) {
            when (o) {
                is LinkOutput.Connect -> control(o.link, o)
                is LinkOutput.Reconnect -> control(o.link, o)
                is LinkOutput.RequestMtu -> control(o.link, o)
                is LinkOutput.Disconnect -> control(o.link, o)
                is LinkOutput.Tune -> withLink(o.link) { link ->
                    val status = link.tune(o.priority, o.phy)
                    if (status != TuneStatus.Applied) delegate.log("[${o.link}] tune ${o.priority}/${o.phy}: $status")
                }
                is LinkOutput.WriteFrame -> {
                    if (o.packet == 0) pending[o.token]?.written?.complete(Unit)
                    writers[o.link]?.trySend(o) ?: delegate.log("write for unknown link ${o.link}")
                }
                is LinkOutput.Heartbeat -> withLens(o.link) { lens ->
                    delegate.heartbeat(lens, o.kind)?.let { execute(scope, submit(it, CompletableDeferred())) }
                }
                is LinkOutput.Probe -> withLens(o.link) { lens ->
                    val probe = delegate.probe(lens, o.kind)
                    if (probe == null) {
                        // The engine stays Ready: a probe that was never sent cannot fail (I110).
                        delegate.log("[$lens] no probe frame for ${o.kind.name}; the link stays up")
                        post(Cmd.Input(LinkInput.ProbeUnavailable(o.link)))
                    } else {
                        execute(scope, submit(probe, CompletableDeferred()))
                    }
                }
                is LinkOutput.Revive -> withLens(o.link) { lens ->
                    scope.launch { post(Cmd.Input(LinkInput.ReviveDone(o.link, delegate.revive(lens, o.steps)))) }
                }
                is LinkOutput.FrameDone -> finish(o.token, o.outcome)
                is LinkOutput.Metric -> delegate.onMetric(o.metric)
                is LinkOutput.StateChanged -> withLens(o.link) { lens -> delegate.onState(lens, o.from, o.to, o.reason) }
            }
        }
    }

    private fun control(id: LinkId, o: LinkOutput) =
        controls[id]?.trySend(o) ?: delegate.log("output for unknown link $id")

    private suspend fun control(id: LinkId, link: GattLink, o: LinkOutput) {
        when (o) {
            is LinkOutput.Connect -> post(Cmd.Input(LinkInput.ConnectDone(id, link.connect(o.opts))))
            is LinkOutput.Reconnect -> post(Cmd.Input(LinkInput.ConnectDone(id, link.connect(o.opts))))
            is LinkOutput.RequestMtu -> post(Cmd.Input(LinkInput.MtuDone(id, link.requestMtu(o.mtu))))
            is LinkOutput.Disconnect -> link.disconnect()
            else -> delegate.log("not a link control output: $o")
        }
    }

    private fun finish(token: FrameToken, outcome: FrameOutcome) {
        val p = pending.remove(token) ?: return
        p.match?.let { if (awaiting[it] == token) awaiting.remove(it) }
        val reply = when (outcome) {
            FrameOutcome.Written -> G2Reply.Written
            is FrameOutcome.Acked -> p.reply?.let { G2Reply.Replied(it) } ?: G2Reply.Written
            is FrameOutcome.Failed -> G2Reply.Failed(outcome.status.toPortResult())
            FrameOutcome.Cancelled -> if (p.expired) G2Reply.TimedOut else G2Reply.Failed(PortResult.Cancelled)
            FrameOutcome.LinkLost -> G2Reply.Failed(PortResult.NotConnected)
            // The glasses never answered although the link is alive: the same as a request timeout for callers.
            FrameOutcome.AckLost -> G2Reply.TimedOut
        }
        if (reply == G2Reply.TimedOut) p.msgId?.let { ledger.expired(p.request.sid, it) }
        if (reply is G2Reply.Failed && p.request.purpose != FramePurpose.Content) {
            delegate.log("${p.request} failed: ${reply.result}")
        }
        p.done.complete(reply)
    }

    /** Wakes the actor with a Tick at the engine's next deadline. */
    private fun reschedule(scope: CoroutineScope) {
        timer?.cancel()
        val deadline = engine.nextDeadline() ?: return
        timer = scope.launch {
            sleep(deadline - clock.now())
            post(Cmd.Input(LinkInput.Tick))
        }
    }

    private suspend fun shutdown() {
        timer?.cancel()
        engine.handle(LinkInput.Stop, clock.now())
        links.values.forEach { it.disconnect() }
        pending.values.forEach { it.done.complete(G2Reply.Failed(PortResult.NotConnected)) }
        pending.clear()
        awaiting.clear()
    }

    private fun post(cmd: Cmd) {
        val result = cmds.trySend(cmd)
        if (result.isFailure) delegate.log("link host closed, dropped $cmd")
    }

    private inline fun withLink(id: LinkId, block: (GattLink) -> Unit) =
        links[id]?.let(block) ?: delegate.log("output for unknown link $id")

    private inline fun withLens(id: LinkId, block: (Lens) -> Unit) =
        G2Links.lens(id)?.let(block) ?: delegate.log("output for unknown link $id")

    private fun CompletableDeferred<G2Reply>.fail(result: PortResult): List<LinkOutput> {
        complete(G2Reply.Failed(result))
        return emptyList()
    }

    /** The engine matches acks per link by this key alone, so it carries the service id too. */
    private fun ackKey(m: Match): Int = if (m.channel == FILE_CHANNEL) FILE_ACK_BASE + m.key else (m.channel shl 8) or m.key

    private companion object {
        /** Pseudo service id for file-service reply matching (acks come on c4 or c5). */
        const val FILE_CHANNEL = -1

        /** File acks are keyed apart from (sid shl 8) or msgId (0..0xFFFF) in the engine's per-link ack space. */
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

internal fun WriteStatus.toPortResult(): PortResult = when (this) {
    WriteStatus.Ok -> PortResult.Ok
    WriteStatus.NotConnected -> PortResult.NotConnected
    is WriteStatus.UnknownCharacteristic -> PortResult.Rejected(null, "characteristic ${ch.characteristic} not found")
    is WriteStatus.TooLong -> PortResult.Rejected(null, "write of $size B exceeds $max B")
    is WriteStatus.Failed -> PortResult.Rejected(code, detail)
}
