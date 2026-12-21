package net.prototux.dotlens.core.link.host

import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.BleCentral
import net.prototux.dotlens.core.link.FrameOutcome
import net.prototux.dotlens.core.link.FrameToken
import net.prototux.dotlens.core.link.GattEvent
import net.prototux.dotlens.core.link.GattLink
import net.prototux.dotlens.core.link.HeartbeatKind
import net.prototux.dotlens.core.link.LinkEngine
import net.prototux.dotlens.core.link.LinkId
import net.prototux.dotlens.core.link.LinkInput
import net.prototux.dotlens.core.link.LinkMetric
import net.prototux.dotlens.core.link.LinkMode
import net.prototux.dotlens.core.link.LinkOutput
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.core.link.OutFrame
import net.prototux.dotlens.core.link.ProbeKind
import net.prototux.dotlens.core.link.ReviveStep
import net.prototux.dotlens.core.link.TuneStatus
import net.prototux.dotlens.core.link.WriteStatus

/**
 * Hosts the sans-IO [LinkEngine] for one device's links: executes its outputs against [GattLink]s, feeds results
 * back as inputs, and matches replies to requests with the device's [codec].
 *
 * All engine calls and all request bookkeeping happen in one actor coroutine (the body of [run]); other
 * coroutines only post commands to it, so no locks are needed. A host runs once.
 */
class LinkHost<Q : LinkRequest, I : Any>(
    private val central: BleCentral,
    private val clock: Clock,
    private val engine: LinkEngine,
    private val codec: LinkCodec<Q, I>,
    private val delegate: Delegate<Q, I>,
    /** Waits for the engine's next deadline; injectable so tests can stretch it like Doze (fix 11). */
    private val sleep: suspend (Duration) -> Unit = { delay(it) },
) {
    interface Delegate<Q, I> {
        /** Every decoded message, in arrival order, after reply matching. */
        suspend fun onInbound(link: LinkId, inbound: I)
        fun onState(link: LinkId, from: LinkState, to: LinkState, reason: String?)
        fun onMetric(metric: LinkMetric)

        /** Runs [steps]; the first that failed, or null. Cancelled when the link leaves Reviving. */
        suspend fun revive(link: LinkId, steps: List<ReviveStep>): ReviveStep?
        fun heartbeat(link: LinkId, kind: HeartbeatKind): Q?
        fun probe(link: LinkId, kind: ProbeKind): Q?
        fun log(message: String)
    }

    private sealed interface Cmd<out Q, out I> {
        class Input(val input: LinkInput) : Cmd<Nothing, Nothing>
        class Submit<Q, I>(val request: Q, val ticket: Ticket<I>) : Cmd<Q, I>
        class Received<I>(val link: LinkId, val inbound: I) : Cmd<Nothing, I>

        /** The caller gave up: [timedOut], or it was cancelled. */
        class GiveUp<I>(val ticket: Ticket<I>, val timedOut: Boolean) : Cmd<Nothing, I>
    }

    private class Ticket<I> {
        val done = CompletableDeferred<LinkReply<I>>()

        /** Completed when the first packet is handed to the radio. */
        val written = CompletableDeferred<Unit>()
    }

    private class Pending<Q, I>(val request: Q, val ticket: Ticket<I>, val link: LinkId, val ackKey: Int?) {
        var reply: I? = null
        var expired = false
    }

    private data class ReplySlot(val link: LinkId, val key: Int)

    private val cmds = Channel<Cmd<Q, I>>(Channel.UNLIMITED)
    private val inbound = Channel<Pair<LinkId, I>>(Channel.UNLIMITED)
    private val links = HashMap<LinkId, GattLink>()
    private val writers = HashMap<LinkId, Channel<LinkOutput.WriteFrame>>()
    private val controls = HashMap<LinkId, Channel<LinkOutput>>()
    private val pending = HashMap<FrameToken, Pending<Q, I>>()
    private val awaiting = HashMap<ReplySlot, FrameToken>()
    private val revives = HashMap<LinkId, Job>()
    private var nextToken = 1L
    private var timer: Job? = null

    // Written by the actor, read by send() on other coroutines.
    @Volatile
    private var running = false

    /**
     * Sends [request] and waits for its end. A caller cancelled meanwhile takes its frame back, so it neither goes
     * out later nor collects the next request's ack; one that was already cancelled when it called (a last
     * goodbye) only stops waiting.
     */
    suspend fun send(request: Q): LinkReply<I> {
        val ticket = Ticket<I>()
        val live = currentCoroutineContext().isActive
        if (!running || !post(Cmd.Submit(request, ticket))) return NOT_CONNECTED
        try {
            return await(request, ticket)
        } catch (e: CancellationException) {
            if (live) post(Cmd.GiveUp(ticket, timedOut = false))
            throw e
        }
    }

    private suspend fun await(request: Q, ticket: Ticket<I>): LinkReply<I> {
        val timeout = request.timeout ?: return ticket.done.await()
        if (request.timeoutFromWrite) {
            // Queue time does not count; a frame that ends without being written (link lost) ends the wait too.
            select {
                ticket.written.onAwait {}
                ticket.done.onAwait {}
            }
        }
        return withTimeoutOrNull(timeout) { ticket.done.await() } ?: run {
            // The engine answers the cancel with FrameDone(Cancelled), which completes the ticket as TimedOut. A host
            // that stopped instead has completed every ticket.
            post(Cmd.GiveUp(ticket, timedOut = true))
            ticket.done.await()
        }
    }

    fun setMode(mode: LinkMode) {
        input(LinkInput.ModeChanged(mode))
    }

    /** Connects to [targets] and serves the links until cancelled. */
    suspend fun run(targets: Map<LinkId, BdAddr>) {
        for ((id, addr) in targets) links[id] = central.link(addr)
        try {
            coroutineScope { serve(targets) }
        } finally {
            // Only now, with every coroutine that could still be inside a connect gone, does a disconnect find
            // whatever that connect left behind.
            withContext(NonCancellable) { links.values.forEach { it.disconnect() } }
        }
    }

    private suspend fun CoroutineScope.serve(targets: Map<LinkId, BdAddr>) {
        launch { for ((id, message) in inbound) delegate.onInbound(id, message) }
        for ((id, link) in links) {
            val writes = Channel<LinkOutput.WriteFrame>(Channel.UNLIMITED)
            writers[id] = writes
            // One writer per link keeps ATT writes in the order the engine emitted them.
            launch { for (w in writes) input(LinkInput.WriteDone(id, w.token, w.packet, link.write(w.ch, w.bytes, w.mode))) }
            // Connect, MTU and disconnect run one at a time per link, in engine order: a recovery emits Disconnect
            // and Reconnect together, and the reconnect must not start on a link still being torn down.
            val control = Channel<LinkOutput>(Channel.UNLIMITED)
            controls[id] = control
            launch { for (o in control) control(id, link, o) }
            // Subscribe before Start so no Connected event is missed.
            launch(start = CoroutineStart.UNDISPATCHED) { collect(id, link) }
        }
        running = true
        try {
            input(LinkInput.Start(targets))
            for (cmd in cmds) {
                execute(this, handle(cmd))
                reschedule(this)
            }
        } finally {
            running = false
            stop()
        }
    }

    private suspend fun collect(id: LinkId, link: GattLink) {
        val decode = codec.decoder(id)
        link.events.collect { event ->
            input(LinkInput.Gatt(id, event))
            if (event is GattEvent.Notify) decode(event)?.let { post(Cmd.Received(id, it)) }
        }
    }

    private fun handle(cmd: Cmd<Q, I>): List<LinkOutput> = when (cmd) {
        is Cmd.Input -> engine.handle(cmd.input, clock.now())
        is Cmd.Submit -> submit(cmd.request, cmd.ticket)
        is Cmd.Received -> received(cmd.link, cmd.inbound)
        is Cmd.GiveUp -> {
            val (token, p) = pending.entries.firstOrNull { it.value.ticket === cmd.ticket } ?: return emptyList()
            p.expired = cmd.timedOut
            engine.handle(LinkInput.Cancel(group(token)), clock.now())
        }
    }

    private fun submit(request: Q, ticket: Ticket<I>): List<LinkOutput> {
        val token = FrameToken(nextToken++)
        val f = when (val e = codec.encode(request, token)) {
            is Encoded.Frame -> e
            is Encoded.Refused -> {
                ticket.done.complete(LinkReply.Refused(e.reason))
                return emptyList()
            }
        }
        f.ackKey?.let { key ->
            awaiting.put(ReplySlot(f.link, key), token)?.let { delegate.log("[${f.link}] reply key $key reused while frame $it still waits") }
        }
        pending[token] = Pending(request, ticket, f.link, f.ackKey)
        // Every frame is its own group, so giving up cancels exactly that frame.
        val frame = OutFrame(token, f.link, f.ch, f.packets, f.mode, f.ackKey, group(token), request.purpose)
        return engine.handle(LinkInput.Send(frame), clock.now())
    }

    private fun received(link: LinkId, message: I): List<LinkOutput> {
        inbound.trySend(link to message)
        val key = codec.replyKey(link, message) ?: return emptyList()
        val token = awaiting.remove(ReplySlot(link, key))
        if (token == null) {
            // Acking the engine with an unsolicited frame could release an unrelated frame or answer the probe.
            if (!codec.unmatched(link, key, message)) delegate.onMetric(LinkMetric.UnmatchedAck(link, key))
            return emptyList()
        }
        codec.matched(token, message)
        pending[token]?.reply = message
        return engine.handle(LinkInput.Ack(link, key), clock.now())
    }

    private fun execute(scope: CoroutineScope, outputs: List<LinkOutput>) {
        for (o in outputs) {
            when (o) {
                is LinkOutput.Connect -> control(o.link, o)
                is LinkOutput.Reconnect -> control(o.link, o)
                is LinkOutput.RequestMtu -> control(o.link, o)
                is LinkOutput.Disconnect -> control(o.link, o)
                is LinkOutput.Tune -> links[o.link]?.let { link ->
                    val status = link.tune(o.priority, o.phy)
                    if (status != TuneStatus.Applied) delegate.log("[${o.link}] tune ${o.priority}/${o.phy}: $status")
                }
                is LinkOutput.WriteFrame -> {
                    if (o.packet == 0) pending[o.token]?.ticket?.written?.complete(Unit)
                    writers[o.link]?.trySend(o) ?: delegate.log("write for unknown link ${o.link}")
                }
                is LinkOutput.Heartbeat ->
                    delegate.heartbeat(o.link, o.kind)?.let { execute(scope, submit(it, Ticket())) }
                is LinkOutput.Probe -> probe(scope, o)
                is LinkOutput.Revive -> revives[o.link] = scope.launch {
                    input(LinkInput.ReviveDone(o.link, delegate.revive(o.link, o.steps)))
                }
                is LinkOutput.FrameDone -> finish(o.token, o.outcome)
                is LinkOutput.Metric -> delegate.onMetric(o.metric)
                is LinkOutput.StateChanged -> {
                    // A runner left over from a lost connection would send its next step into the new one.
                    if (o.from == LinkState.Reviving) revives.remove(o.link)?.cancel()
                    delegate.onState(o.link, o.from, o.to, o.reason)
                }
            }
        }
    }

    private fun probe(scope: CoroutineScope, o: LinkOutput.Probe) {
        val probe = delegate.probe(o.link, o.kind)
        if (probe != null) return execute(scope, submit(probe, Ticket()))
        // The engine stays Ready: a probe that was never sent cannot fail (I110).
        delegate.log("[${o.link}] no probe frame for ${o.kind.name}; the link stays up")
        input(LinkInput.ProbeUnavailable(o.link))
    }

    private fun control(id: LinkId, o: LinkOutput) {
        controls[id]?.trySend(o) ?: delegate.log("output for unknown link $id")
    }

    private suspend fun control(id: LinkId, link: GattLink, o: LinkOutput) {
        when (o) {
            is LinkOutput.Connect -> input(LinkInput.ConnectDone(id, link.connect(o.opts)))
            is LinkOutput.Reconnect -> input(LinkInput.ConnectDone(id, link.connect(o.opts)))
            is LinkOutput.RequestMtu -> input(LinkInput.MtuDone(id, link.requestMtu(o.mtu)))
            is LinkOutput.Disconnect -> link.disconnect()
            else -> delegate.log("not a link control output: $o")
        }
    }

    private fun finish(token: FrameToken, outcome: FrameOutcome) {
        val p = pending.remove(token) ?: return
        p.ackKey?.let { key -> ReplySlot(p.link, key).let { if (awaiting[it] == token) awaiting.remove(it) } }
        val reply: LinkReply<I> = when (outcome) {
            FrameOutcome.Written -> LinkReply.Written
            is FrameOutcome.Acked -> p.reply?.let { LinkReply.Replied(it) } ?: LinkReply.Written
            is FrameOutcome.Failed -> LinkReply.Failed(outcome.status)
            FrameOutcome.Cancelled -> if (p.expired) LinkReply.TimedOut else LinkReply.Cancelled
            FrameOutcome.LinkLost -> NOT_CONNECTED
            // The device never answered although the link is alive: the same as a request timeout for callers.
            FrameOutcome.AckLost -> LinkReply.TimedOut
        }
        codec.finished(token, p.request, reply)
        p.ticket.done.complete(reply)
    }

    /** Wakes the actor with a Tick at the engine's next deadline. */
    private fun reschedule(scope: CoroutineScope) {
        timer?.cancel()
        val deadline = engine.nextDeadline() ?: return
        timer = scope.launch {
            sleep(deadline - clock.now())
            input(LinkInput.Tick)
        }
    }

    /** Answers every caller, those whose request never left the command queue included: some wait uncancellably. */
    private fun stop() {
        engine.handle(LinkInput.Stop, clock.now())
        cmds.close()
        while (true) {
            val cmd = cmds.tryReceive().getOrNull() ?: break
            if (cmd is Cmd.Submit) cmd.ticket.done.complete(NOT_CONNECTED)
        }
        pending.values.forEach { it.ticket.done.complete(NOT_CONNECTED) }
        pending.clear()
        awaiting.clear()
    }

    private fun input(input: LinkInput) {
        post(Cmd.Input(input))
    }

    /** False once the host has stopped. */
    private fun post(cmd: Cmd<Q, I>): Boolean = cmds.trySend(cmd).isSuccess

    private fun group(token: FrameToken) = "frame-${token.value}"

    private companion object {
        val NOT_CONNECTED = LinkReply.Failed(WriteStatus.NotConnected)
    }
}
