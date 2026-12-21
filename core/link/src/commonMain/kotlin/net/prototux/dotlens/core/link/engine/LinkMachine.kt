package net.prototux.dotlens.core.link.engine

import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.ConnectResult
import net.prototux.dotlens.core.link.FrameOutcome
import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.core.link.GattEvent
import net.prototux.dotlens.core.link.HeartbeatPlan
import net.prototux.dotlens.core.link.LinkEngine
import net.prototux.dotlens.core.link.LinkId
import net.prototux.dotlens.core.link.LinkInput
import net.prototux.dotlens.core.link.LinkMetric
import net.prototux.dotlens.core.link.LinkMode
import net.prototux.dotlens.core.link.LinkOutput
import net.prototux.dotlens.core.link.LinkPolicy
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.core.link.LinkState.Connecting
import net.prototux.dotlens.core.link.LinkState.Error
import net.prototux.dotlens.core.link.LinkState.Idle
import net.prototux.dotlens.core.link.LinkState.Negotiating
import net.prototux.dotlens.core.link.LinkState.Probing
import net.prototux.dotlens.core.link.LinkState.Ready
import net.prototux.dotlens.core.link.LinkState.Recovering
import net.prototux.dotlens.core.link.LinkState.Reviving
import net.prototux.dotlens.core.link.OutFrame
import net.prototux.dotlens.core.link.ProbePlan
import net.prototux.dotlens.core.link.RecoveryCause
import net.prototux.dotlens.core.link.ReviveStep
import net.prototux.dotlens.core.link.WriteStatus
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The implementation behind [LinkEngine]. Each link has one [LinkState], changed only by [moveTo] (fix 16).
 * Recovery starts only on link loss, a failed probe, a failed revive or init, an exhausted connect loop or an
 * unavailable adapter; a failed write ends its frame and nothing else (fix 5).
 */
internal class LinkMachine(
    private val policy: LinkPolicy,
    heartbeat: HeartbeatPlan,
    private val probe: ProbePlan,
) {
    private val slots = LinkedHashMap<LinkId, Slot>()
    private val beats = HeartbeatSchedule(heartbeat)
    private val out = ArrayList<LinkOutput>()
    private var mode = LinkMode.Native

    /** Heartbeat grid origin: the first Start. */
    private var anchor: Instant? = null

    /** The deadline handed to the host after the previous input; a host far past it was asleep. */
    private var expectedBy: Instant? = null

    fun state(link: LinkId): LinkState = slots[link]?.state ?: Idle

    fun handle(input: LinkInput, now: Instant): List<LinkOutput> {
        val stalled = expectedBy?.let { now - it > HOST_STALL_TOLERANCE } ?: false
        dispatch(input, now)
        for (s in slots.values) advance(s, now, stalled)
        expectedBy = nextDeadline()
        return out.toList().also { out.clear() }
    }

    fun nextDeadline(): Instant? = slots.values.mapNotNull { deadlineOf(it) }.minOrNull()

    private fun dispatch(input: LinkInput, now: Instant) {
        when (input) {
            is LinkInput.Start -> start(input.targets, now)
            LinkInput.Stop -> slots.values.forEach { stop(it) }
            LinkInput.Tick -> Unit
            is LinkInput.Gatt -> slots[input.link]?.let { onGatt(it, input.event, now) }
            is LinkInput.ConnectDone -> slots[input.link]?.let { onConnectDone(it, input.result, now) }
            is LinkInput.MtuDone -> slots[input.link]?.let { onMtu(it, input.mtu, now) }
            is LinkInput.WriteDone -> slots[input.link]?.let { onWriteDone(it, input, now) }
            is LinkInput.Send -> send(input.frame, now)
            is LinkInput.Ack -> onAck(input.link, input.key, now)
            is LinkInput.Cancel -> slots.values.forEach { it.outbox.cancel(input.group, out) }
            is LinkInput.ModeChanged -> changeMode(input.mode, now)
            is LinkInput.ReviveDone -> slots[input.link]?.let { onReviveDone(it, input.failed, now) }
            is LinkInput.ProbeUnavailable -> slots[input.link]?.let { probeUnavailable(it) }
        }
    }

    /** Timers due at [now], then the write queue. Runs after every input, so a late Tick loses nothing. */
    private fun advance(s: Slot, now: Instant, stalled: Boolean) {
        when (s.state) {
            Connecting -> if (due(s.retryAt, now)) {
                s.retryAt = null
                emitConnect(s)
            }
            Recovering -> if (due(s.recoveryDueAt, now)) connect(s, now, s.reconnectCause, "reconnect")
            Ready -> if (due(s.watchdogAt, now)) watchdogTick(s, now)
            Probing -> if (due(s.probeDeadline, now)) probeExpired(s, now, stalled)
            Idle, Negotiating, Reviving, Error -> Unit
        }
        if (s.active) beats.fire(s.id, anchorOr(now), now, out)
        s.outbox.pump(now, s.mtu, s::allows, out)
    }

    private fun deadlineOf(s: Slot): Instant? = listOfNotNull(
        s.retryAt.takeIf { s.state == Connecting },
        s.recoveryDueAt.takeIf { s.state == Recovering },
        s.watchdogAt.takeIf { s.state == Ready },
        s.probeDeadline.takeIf { s.state == Probing },
        if (s.active) beats.nextFor(s.id) else null,
        s.outbox.nextDeadline(s::allows),
    ).minOrNull()

    // --- connect (fixes 4, 14) ---

    /** Links already running keep going; a link that is Idle or in Error starts over (a new session). */
    private fun start(targets: Map<LinkId, BdAddr>, now: Instant) {
        if (anchor == null) anchor = now
        for ((id, addr) in targets) {
            val old = slots[id]
            if (old != null && old.state != Idle && old.state != Error) continue
            val s = Slot(id, addr, policy, old?.state ?: Idle)
            slots[id] = s
            connect(s, now, cause = null, reason = "start")
        }
    }

    private fun connect(s: Slot, now: Instant, cause: RecoveryCause?, reason: String) {
        s.cycleStartedAt = now
        s.connectAttempts = 0
        s.reconnectCause = cause
        s.recoveryDueAt = null
        moveTo(s, Connecting, reason)
        emitConnect(s)
    }

    /** Always the cached address: the engine never scans (fix 14). */
    private fun emitConnect(s: Slot) {
        val cause = s.reconnectCause
        out += if (cause == null) {
            LinkOutput.Connect(s.id, s.addr, policy.connect)
        } else {
            LinkOutput.Reconnect(s.id, s.addr, policy.connect, cause)
        }
    }

    private fun onConnectDone(s: Slot, result: ConnectResult, now: Instant) {
        if (s.state != Connecting || s.retryAt != null) {
            // A connect that completes after Stop or Error must not leave an orphan connection behind.
            if (result is ConnectResult.Connected && (s.state == Idle || s.state == Error)) {
                out += LinkOutput.Disconnect(s.id)
            }
            return
        }
        when (result) {
            is ConnectResult.Connected -> {
                s.mtu = result.mtu
                s.mtuRequests = 0
                moveTo(s, Negotiating, "connected")
                requestMtu(s)
                out += LinkOutput.Tune(s.id, policy.priority, policy.phy)
            }
            is ConnectResult.Failed -> connectFailed(s, result, now)
            is ConnectResult.MissingCharacteristics ->
                fail(s, "missing characteristics: ${result.missing}", linkUp = true)
            // Bluetooth off, rfkill, suspend: transient. Retried at the recovery rate until the adapter is back.
            is ConnectResult.AdapterUnavailable ->
                recover(s, RecoveryCause.ConnectFailed, now, linkUp = false, reason = "adapter unavailable: ${result.detail}")
        }
    }

    /**
     * The connect loop of fix 4, completed here for adapters that try once per call (BlueZ). An adapter that
     * retries itself (Android: autoConnect + `ConnectOpts.attempts`) reports all its attempts, so the engine
     * adds none. After the loop the link recovers, rate-limited, without end.
     */
    private fun connectFailed(s: Slot, result: ConnectResult.Failed, now: Instant) {
        s.connectAttempts += result.attempts.coerceAtLeast(1)
        if (s.connectAttempts < policy.connect.attempts) {
            s.retryAt = now + policy.connect.retryDelay
        } else {
            val why = "connect failed after ${s.connectAttempts} attempts: ${result.detail}"
            recover(s, RecoveryCause.ConnectFailed, now, linkUp = false, reason = why)
        }
    }

    // --- negotiation (fix 1) and init/revive (fixes 10, 15) ---

    private fun requestMtu(s: Slot) {
        s.mtuRequests++
        out += LinkOutput.RequestMtu(s.id, policy.requestMtu)
    }

    /** Below [LinkPolicy.minMtu] the largest frame would be truncated: retry, then fail loudly, never carry on. */
    private fun onMtu(s: Slot, mtu: Int?, now: Instant) {
        if (s.state != Negotiating) return
        if (mtu == null) {
            // Not a small MTU but no link. The adapter's Disconnected may still be on its way, or never come.
            return recover(s, RecoveryCause.LinkLost, now, linkUp = true, reason = "link lost during the MTU exchange")
        }
        s.mtu = mtu
        out += LinkOutput.Metric(LinkMetric.MtuNegotiated(s.id, mtu))
        when {
            mtu >= policy.minMtu -> negotiated(s, now)
            s.mtuRequests <= policy.mtuRetries -> requestMtu(s)
            else -> {
                val why = "MTU $mtu below the required ${policy.minMtu} after ${s.mtuRequests} requests"
                fail(s, why, linkUp = true)
            }
        }
    }

    private fun negotiated(s: Slot, now: Instant) {
        val steps = if (s.initDone) policy.reviveSteps[mode].orEmpty() else policy.initSteps
        if (steps.isEmpty()) {
            ready(s, now, "negotiated")
        } else {
            moveTo(s, Reviving, if (s.initDone) "revive" else "init")
            out += LinkOutput.Revive(s.id, steps)
        }
    }

    /**
     * A failed revive is a dead slot: recover. A failed init (fix 10) may be one lost reply, so it is retried
     * through the same rate-limited recovery [LinkPolicy.initRetries] times; only then is it Error.
     */
    private fun onReviveDone(s: Slot, failed: ReviveStep?, now: Instant) {
        if (s.state != Reviving) return
        when {
            failed == null -> ready(s, now, if (s.initDone) "revived" else "initialised")
            s.initDone ->
                recover(s, RecoveryCause.ReviveFailed, now, linkUp = true, reason = "revive step ${failed.name} failed")
            s.initFailures++ < policy.initRetries -> {
                val why = "init step ${failed.name} failed (attempt ${s.initFailures} of ${policy.initRetries + 1})"
                recover(s, RecoveryCause.ReviveFailed, now, linkUp = true, reason = why)
            }
            else -> fail(s, "init step ${failed.name} failed ${s.initFailures} times", linkUp = true)
        }
    }

    private fun ready(s: Slot, now: Instant, reason: String) {
        moveTo(s, Ready, reason)
        s.initDone = true
        s.reconnectCause = null
        s.badTicks = 0
        s.writesFailing = false
        s.watchdogAt = watchdogFrom(s, now)
        beats.arm(s.id, mode, anchorOr(now), now)
        s.lostAt?.let { out += LinkOutput.Metric(LinkMetric.Reconnected(s.id, now - it)) }
        s.lostAt = null
    }

    // --- link events and frames ---

    private fun onGatt(s: Slot, event: GattEvent, now: Instant) {
        when (event) {
            is GattEvent.Disconnected -> if (s.state in LINK_UP) {
                val r = event.reason
                val why = "disconnected (code ${r.code}, ${if (r.byLocal) "local" else "remote"}) ${r.detail}".trim()
                recover(s, RecoveryCause.LinkLost, now, linkUp = false, reason = why)
            }
            is GattEvent.MtuChanged -> if (s.state in LINK_UP) s.mtu = event.mtu
            is GattEvent.PhyChanged -> out += LinkOutput.Metric(LinkMetric.PhyObserved(s.id, event.tx, event.rx))
            GattEvent.Connected, is GattEvent.Notify -> Unit
        }
    }

    /** Frames are queued from Connecting on and flow once Ready; with no link to come they fail at once. */
    private fun send(frame: OutFrame, now: Instant) {
        val s = slots[frame.link]
        if (s == null || s.state == Idle || s.state == Error) {
            out += LinkOutput.FrameDone(frame.token, FrameOutcome.Failed(WriteStatus.NotConnected))
            return
        }
        s.outbox.enqueue(frame)
        // The first probe frame after a Probe request is the one whose ack answers it: only now is the link
        // Probing, so a driver with no probe frame never leaves it in a probe that cannot be answered.
        if (frame.purpose == FramePurpose.Probe && s.state == Ready && s.probeRequested) {
            s.probeRequested = false
            moveTo(s, Probing, "${s.badTicks} bad ticks")
            s.probeStartedAt = now
            s.probeDeadline = now + probe.timeout
            s.probeToken = frame.token
        }
    }

    /**
     * A failed write ends its frame and nothing else (fix 5), except a heartbeat on an [ProbePlan.unwatched]
     * link: there the heartbeat write is the only liveness signal, so its failure recovers the link. On a watched
     * link writes that keep failing are bad ticks: a failed write leaves nothing outstanding, so without this a
     * radio that refuses everything would look idle.
     */
    private fun onWriteDone(s: Slot, input: LinkInput.WriteDone, now: Instant) {
        when (input.status) {
            WriteStatus.Ok -> s.writesFailing = false
            WriteStatus.NotConnected, is WriteStatus.Failed -> s.writesFailing = true
            // The frame's fault, not the link's.
            is WriteStatus.TooLong, is WriteStatus.UnknownCharacteristic -> Unit
        }
        val failed = s.outbox.onWriteDone(input.token, input.packet, input.status, now, out) ?: return
        if (failed.purpose == FramePurpose.Heartbeat && s.id in probe.unwatched && s.state in LINK_UP) {
            recover(s, RecoveryCause.ProbeFailed, now, linkUp = true, reason = "heartbeat write failed: ${input.status}")
        }
    }

    private fun onAck(link: LinkId, key: Int, now: Instant) {
        val s = slots[link]
        if (s == null) {
            out += LinkOutput.Metric(LinkMetric.UnmatchedAck(link, key))
            return
        }
        val frame = s.outbox.onAck(key, now, out) ?: return
        if (s.state == Probing && frame.token == s.probeToken) probeAnswered(s, now)
    }

    private fun changeMode(m: LinkMode, now: Instant) {
        if (mode == m) return
        mode = m
        slots.values.filter { it.active }.forEach { beats.arm(it.id, m, anchorOr(now), now) }
    }

    // --- watchdog (fix 12) ---

    /** Null for an unwatched link: the watchdog never runs there. */
    private fun watchdogFrom(s: Slot, now: Instant): Instant? = if (s.id in probe.unwatched) null else now + probe.tick

    /** One evaluation per due tick, however late: a host stall counts as one bad tick, not as many. */
    private fun watchdogTick(s: Slot, now: Instant) {
        s.watchdogAt = now + probe.tick
        // A probe asked for a tick ago never came: the driver has none, which is no evidence against the link.
        if (s.probeRequested) return probeUnavailable(s)
        val oldest = s.outbox.oldestOutstandingAt()
        if (!s.writesFailing && (oldest == null || now - oldest <= probe.tick)) {
            s.badTicks = 0
            return
        }
        s.badTicks++
        out += LinkOutput.Metric(LinkMetric.BadTick(s.id, s.badTicks))
        if (s.badTicks >= probe.badThreshold) startProbe(s, now)
    }

    /**
     * Without a probe for the current mode the engine cannot tell a wedged ack from a dead slot, so it only
     * reports bad ticks; tearing down on bad ticks alone is the reconnect loop fix 12 removed.
     */
    private fun startProbe(s: Slot, now: Instant) {
        val kind = probe.kinds[mode] ?: return
        s.probeRequested = true
        out += LinkOutput.Probe(s.id, kind)
    }

    /** No probe frame for this link: stay Ready and count bad ticks from zero again (P1 review minor). */
    private fun probeUnavailable(s: Slot) {
        if (!s.probeRequested) return
        s.probeRequested = false
        s.badTicks = 0
    }

    private fun probeAnswered(s: Slot, now: Instant) {
        val since = s.probeStartedAt ?: now
        moveTo(s, Ready, "probe acked")
        s.outbox.abandonAcksIssuedBefore(since, out)
        s.badTicks = 0
        s.writesFailing = false
        s.watchdogAt = watchdogFrom(s, now)
        s.probeStartedAt = null
        s.probeDeadline = null
        s.probeToken = null
    }

    /** After a host stall (Doze, fix 11) the probe gets a full window: our own sleep is not the link's fault. */
    private fun probeExpired(s: Slot, now: Instant, stalled: Boolean) {
        if (stalled) {
            s.probeDeadline = now + probe.timeout
            return
        }
        recover(s, RecoveryCause.ProbeFailed, now, linkUp = true, reason = "probe not acked within ${probe.timeout}")
    }

    // --- recovery (fixes 13, 14, 15) and terminal states ---

    /**
     * Ends every frame with [FrameOutcome.LinkLost] and schedules a Reconnect to the cached address no sooner
     * than [LinkPolicy.recoveryMinInterval] after the previous connect cycle began (fix 13).
     */
    private fun recover(s: Slot, cause: RecoveryCause, now: Instant, linkUp: Boolean, reason: String) {
        moveTo(s, Recovering, reason)
        deactivate(s)
        s.outbox.flush(FrameOutcome.LinkLost, out)
        if (linkUp) out += LinkOutput.Disconnect(s.id)
        out += LinkOutput.Metric(LinkMetric.Recovery(s.id, cause))
        if (s.lostAt == null && cause != RecoveryCause.ConnectFailed) s.lostAt = now
        s.reconnectCause = cause
        val earliest = s.cycleStartedAt?.plus(policy.recoveryMinInterval)
        s.recoveryDueAt = if (earliest != null && earliest > now) earliest else now
    }

    private fun fail(s: Slot, reason: String, linkUp: Boolean) {
        moveTo(s, Error, reason)
        deactivate(s)
        s.outbox.flush(FrameOutcome.Failed(WriteStatus.NotConnected), out)
        if (linkUp) out += LinkOutput.Disconnect(s.id)
        s.lostAt = null
        s.reconnectCause = null
    }

    private fun stop(s: Slot) {
        if (s.state == Idle) return
        val connected = s.state != Error
        moveTo(s, Idle, "stopped")
        deactivate(s)
        s.outbox.flush(FrameOutcome.Cancelled, out)
        if (connected) out += LinkOutput.Disconnect(s.id)
        s.lostAt = null
        s.reconnectCause = null
    }

    private fun deactivate(s: Slot) {
        beats.disarm(s.id)
        s.clearTimers()
    }

    private fun moveTo(s: Slot, to: LinkState, reason: String) {
        if (s.state == to) return
        out += LinkOutput.StateChanged(s.id, s.state, to, reason)
        s.state = to
    }

    private fun anchorOr(now: Instant): Instant = anchor ?: now.also { anchor = it }

    private fun due(at: Instant?, now: Instant): Boolean = at != null && at <= now

    companion object {
        private val LINK_UP = setOf(Negotiating, Reviving, Ready, Probing)

        /**
         * How far past [LinkEngine.nextDeadline] an input may arrive before the gap counts as a host stall
         * (Doze gaps of 13-28 s were seen by g2cc, fix 11). Our choice, unverified on hardware.
         */
        val HOST_STALL_TOLERANCE = 2.seconds
    }
}
