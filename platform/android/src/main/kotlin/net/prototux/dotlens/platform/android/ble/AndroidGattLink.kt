package net.prototux.dotlens.platform.android.ble

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.CharId
import net.prototux.dotlens.core.link.ConnPriority
import net.prototux.dotlens.core.link.ConnectOpts
import net.prototux.dotlens.core.link.ConnectResult
import net.prototux.dotlens.core.link.DisconnectReason
import net.prototux.dotlens.core.link.GattEvent
import net.prototux.dotlens.core.link.GattLink
import net.prototux.dotlens.core.link.Phy
import net.prototux.dotlens.core.link.PhyPref
import net.prototux.dotlens.core.link.ReadResult
import net.prototux.dotlens.core.link.TuneStatus
import net.prototux.dotlens.core.link.WriteMode
import net.prototux.dotlens.core.link.WriteStatus
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal data class GattTiming(
    /** Service discovery; v1 `GattDevice.connect` used 10 s. */
    val discovery: Duration = 10.seconds,
    /** One write, CCCD write or MTU exchange; v1 used 3-5 s. Ours, unverified on hardware. */
    val op: Duration = 5.seconds,
)

/**
 * One address as a [GattLink] over Android's GATT client, written against [GattDialer]/[GattPort] so it
 * runs on the JVM in tests. Ported from evenapp v1 `ble/GattDevice.kt` (op queue, CCCD choice), with:
 * - autoConnect + [ConnectOpts.attempts] x [ConnectOpts.retryDelay] (g2cc fix 4). An autoConnect attempt that
 *   times out is not closed: the client stays pending with the Bluetooth stack, which connects it while the CPU
 *   sleeps, and the next attempt (of this or a later [connect]) adopts it instead of dialling again (decision
 *   D26). A pending client the stack connects while nobody waits holds [StackWake] until the caller comes back.
 *   A direct connect (autoConnect off) is still closed on timeout;
 * - every write's callback status checked and returned as [WriteStatus], never thrown (fixes 5, 10); a failed
 *   write never drops the link (v1 `G2Session.kt:317` force-reconnect is not ported);
 * - the MTU taken only from a successful `onMtuChanged`, never assumed (v1 assumed 247; fix 1). The minimum
 *   check and the retry are the engine's (`LinkPolicy.minMtu`, `mtuRetries`);
 * - BALANCED priority and a 2M PHY hint in [tune], the PHY in effect reported as [GattEvent.PhyChanged]
 *   (fixes 2, 3);
 * - no bonding (fix 9): [GattPort] has no such call;
 * - [read] queued with the writes (one GATT operation at a time).
 *
 * [GattEvent.Connected] is emitted once a connect has fully succeeded, [GattEvent.Disconnected] exactly once
 * when that link ends. A link that drops in the instant between the last setup step and [connect] returning
 * is reported as connected; its writes then fail with [WriteStatus.NotConnected] until the engine's
 * watchdog recovers it.
 */
internal class AndroidGattLink(
    override val addr: BdAddr,
    private val dialer: GattDialer,
    private val timing: GattTiming = GattTiming(),
    private val sleep: suspend (Duration) -> Unit = { delay(it) },
    private val stackWake: StackWake = StackWake.NONE,
    private val log: (String) -> Unit = {},
) : GattLink {

    private sealed interface ConnState {
        data object Up : ConnState
        data class Dropped(val status: Int) : ConnState
    }

    /** One `connectGatt` call. Callbacks of a client that is no longer [current] are ignored. */
    private class Client(val autoConnect: Boolean) {
        @Volatile var port: GattPort? = null
        val state = CompletableDeferred<ConnState>()
        val lost = AtomicBoolean(false)

        /** An attempt is waiting for [state] (from the dial on); a connect while nobody waits needs [StackWake]. */
        @Volatile var awaited = true

        /** Left with the stack by a timed-out autoConnect attempt, for the next attempt to adopt (D26). */
        @Volatile var pending = false
    }

    private val _events = MutableSharedFlow<GattEvent>(extraBufferCapacity = EVENT_BUFFER)
    override val events: Flow<GattEvent> = _events.asSharedFlow()

    private val queue = GattOpQueue()
    private val current = AtomicReference<Client?>(null)

    /** The client of a fully set-up link; non-null exactly while connected. */
    private val session = AtomicReference<Client?>(null)
    private val mtu = AtomicInteger(ATT_DEFAULT_MTU)
    private val localDisconnect = AtomicBoolean(false)

    /** The value of the read in flight; reads run one at a time on [queue]. */
    private val readValue = AtomicReference<ByteArray?>(null)

    @Volatile private var notifying: Set<CharId> = emptySet()

    override suspend fun connect(opts: ConnectOpts): ConnectResult {
        session.get()?.let { return ConnectResult.Connected(mtu.get()) }
        return retryConnect(opts, sleep, { log("$addr: $it") }) { attempt(opts) }
    }

    private suspend fun attempt(opts: ConnectOpts): Attempt {
        localDisconnect.set(false)
        mtu.set(ATT_DEFAULT_MTU)
        dialer.unavailable()?.let { why ->
            // A client left pending does not outlive Bluetooth being switched off: dial again once it is back.
            current.get()?.let(::release)
            return Attempt.Done(ConnectResult.AdapterUnavailable(why))
        }
        // An adopted client already has its port; a fresh one is dialled.
        val c = adoptPending(opts) ?: Client(opts.autoConnect)
        if (c.port == null) {
            current.set(c)
            c.port = when (val d = dialer.dial(opts.autoConnect, Callbacks(c), opts.mayBeRandomStatic)) {
                is Dial.Started -> d.port
                is Dial.Unavailable -> {
                    current.compareAndSet(c, null)
                    return Attempt.Done(ConnectResult.AdapterUnavailable(d.detail))
                }
                is Dial.Failed -> {
                    current.compareAndSet(c, null)
                    return Attempt.Retry(null, d.detail)
                }
            }
        }
        when (val up = awaitState(c, opts.attemptTimeout)) {
            ConnState.Up -> c.pending = false
            is ConnState.Dropped -> return abandon(c, Attempt.Retry(up.status, "connect failed: ${disconnectName(up.status)}"))
            null -> return if (c.autoConnect) leavePending(c, opts) else abandon(c, Attempt.Retry(null, "no connection within ${opts.attemptTimeout}"))
        }
        return setUp(c, c.port ?: return abandon(c, Attempt.Retry(null, "no GATT client")), opts)
    }

    /**
     * Waits for [c]'s connection state. [Client.awaited] and the state are checked crosswise with the callback,
     * so a connect landing at the timeout is either seen here or holds [StackWake], never neither.
     */
    private suspend fun awaitState(c: Client, timeout: Duration): ConnState? {
        c.awaited = true
        val state = withTimeoutOrNull(timeout) { c.state.await() }
        c.awaited = false
        return state ?: if (c.state.isCompleted) c.state.await() else null
    }

    /** The client a timed-out attempt left with the stack, if this attempt may wait on it; else it is released. */
    private fun adoptPending(opts: ConnectOpts): Client? {
        val c = current.get()?.takeIf { it.pending } ?: return null
        if (opts.autoConnect && !c.lost.get()) return c
        release(c)
        return null
    }

    private fun leavePending(c: Client, opts: ConnectOpts): Attempt {
        if (!c.pending) log("$addr: not reachable within ${opts.attemptTimeout}; the connection stays pending with the Bluetooth stack")
        c.pending = true
        return Attempt.Retry(null, "no connection within ${opts.attemptTimeout}, left pending with the Bluetooth stack")
    }

    private suspend fun setUp(c: Client, port: GattPort, opts: ConnectOpts): Attempt {
        val discovered = queue.run(OpKey.Discover, timing.discovery) { port.discoverServices() }
        if (discovered != OpOutcome.Done(GattCodes.GATT_SUCCESS)) {
            return abandon(c, Attempt.Retry(codeOf(discovered), "service discovery: ${describe(discovered)}"))
        }
        val missing = opts.notify.filterNot(port::has).toSet()
        if (missing.isNotEmpty()) return abandon(c, Attempt.Done(ConnectResult.MissingCharacteristics(missing)))
        // Routed before the CCCD writes so a notification right after the first one is not lost.
        notifying = opts.notify
        for (ch in opts.notify) {
            val r = queue.run(OpKey.Descriptor(ch), timing.op) { port.enableNotify(ch) }
            if (r != OpOutcome.Done(GattCodes.GATT_SUCCESS)) {
                return abandon(c, Attempt.Retry(codeOf(r), "enabling notifications on $ch: ${describe(r)}"))
            }
        }
        session.set(c)
        // A drop between the last CCCD write and here: whoever clears the session, the attempt failed.
        if (c.lost.get()) {
            session.compareAndSet(c, null)
            return abandon(c, Attempt.Retry(null, "link dropped during setup"))
        }
        emit(GattEvent.Connected)
        return Attempt.Done(ConnectResult.Connected(mtu.get()))
    }

    /** Releases a failed attempt's client so Android neither leaks it nor auto-reconnects it behind our back. */
    private fun abandon(c: Client, result: Attempt): Attempt {
        release(c)
        return result
    }

    private fun release(c: Client) {
        current.compareAndSet(c, null)
        queue.abortAll()
        notifying = emptySet()
        if (c.pending) stackWake.release()
        c.pending = false
        c.port?.let { it.disconnect(); it.close() }
    }

    override suspend fun write(ch: CharId, data: ByteArray, mode: WriteMode): WriteStatus {
        val port = session.get()?.port ?: return WriteStatus.NotConnected
        if (!port.has(ch)) return WriteStatus.UnknownCharacteristic(ch)
        val max = maxWriteLength(mtu.get(), mode)
        if (data.size > max) return WriteStatus.TooLong(data.size, max)
        val status = when (val r = queue.run(OpKey.Write(ch), timing.op) { port.write(ch, data, mode) }) {
            is OpOutcome.Done -> writeStatusOf(r.status, data.size, max)
            is OpOutcome.NotStarted -> startStatusOf(r.code)
            OpOutcome.TimedOut -> WriteStatus.Failed(null, "no write callback within ${timing.op}")
            OpOutcome.Aborted -> WriteStatus.NotConnected
        }
        if (status != WriteStatus.Ok) log("$addr: write to $ch: $status")
        return status
    }

    override suspend fun read(ch: CharId): ReadResult {
        val port = session.get()?.port ?: return ReadResult.Failed(WriteStatus.NotConnected)
        if (!port.has(ch)) return ReadResult.Failed(WriteStatus.UnknownCharacteristic(ch))
        val r = queue.run(OpKey.Read(ch), timing.op) {
            readValue.set(null)
            port.read(ch)
        }
        val value = readValue.getAndSet(null)
        val result = when (r) {
            is OpOutcome.Done -> when {
                r.status != GattCodes.GATT_SUCCESS -> ReadResult.Failed(readStatusOf(r.status))
                value == null -> ReadResult.Failed(WriteStatus.Failed(null, "read callback without a value"))
                else -> ReadResult.Value(value)
            }
            is OpOutcome.NotStarted -> ReadResult.Failed(startStatusOf(r.code))
            OpOutcome.TimedOut -> ReadResult.Failed(WriteStatus.Failed(null, "no read callback within ${timing.op}"))
            OpOutcome.Aborted -> ReadResult.Failed(WriteStatus.NotConnected)
        }
        if (result is ReadResult.Failed) log("$addr: read of $ch: ${result.status}")
        return result
    }

    override suspend fun requestMtu(mtu: Int): Int? {
        val port = session.get()?.port ?: return null
        val r = queue.run(OpKey.Mtu, timing.op) { port.requestMtu(mtu) }
        if (r == OpOutcome.Aborted) return null
        val effective = this.mtu.get()
        when {
            r != OpOutcome.Done(GattCodes.GATT_SUCCESS) -> log("$addr: MTU request for $mtu: ${describe(r)}; in effect $effective")
            effective < mtu -> log("$addr: asked MTU $mtu, the peer gave $effective")
        }
        return effective
    }

    /** Not queued: Android does not gate priority and PHY requests on the one-op rule. */
    override fun tune(priority: ConnPriority, phy: PhyPref): TuneStatus {
        val port = session.get()?.port ?: return TuneStatus.Failed
        val prio = port.requestPriority(priority)
        val phyOk = port.preferPhy(phy)
        if (!prio || !phyOk) log("$addr: tune refused (priority $priority: $prio, PHY $phy: $phyOk)")
        return if (prio && phyOk) TuneStatus.Applied else TuneStatus.Failed
    }

    /**
     * Ends the session before releasing the client, so a later [connect] never reuses a dying link. A client
     * pending with the stack is closed too: after this nothing reconnects until the next [connect].
     */
    override suspend fun disconnect() {
        localDisconnect.set(true)
        val c = current.getAndSet(null) ?: return
        if (c.pending) stackWake.release()
        c.pending = false
        queue.abortAll()
        notifying = emptySet()
        c.state.complete(ConnState.Dropped(GattCodes.GATT_SUCCESS))
        if (session.compareAndSet(c, null)) {
            emit(GattEvent.Disconnected(DisconnectReason(code = null, byLocal = true, detail = "local disconnect")))
        }
        c.port?.let { it.disconnect(); it.close() }
    }

    private fun emit(event: GattEvent) {
        if (!_events.tryEmit(event)) log("$addr: event buffer full, dropped $event")
    }

    private inner class Callbacks(private val c: Client) : GattCallbacks {
        private fun live() = current.get() === c

        override fun onConnectionState(status: Int, connected: Boolean) {
            if (connected) {
                c.state.complete(ConnState.Up)
                if (live() && c.autoConnect && !c.awaited) {
                    log("$addr: the Bluetooth stack connected the pending link; waiting for the next connect")
                    stackWake.hold()
                }
                return
            }
            c.lost.set(true)
            c.state.complete(ConnState.Dropped(status))
            if (!live()) return
            // No wake for a pending client the stack gave up on: a refusal loop must not keep the CPU awake.
            if (c.pending) log("$addr: the pending connection ended (${disconnectName(status)}); the next attempt dials again")
            queue.abortAll()
            if (!session.compareAndSet(c, null)) return
            current.compareAndSet(c, null)
            notifying = emptySet()
            // Closed at once: an open autoConnect client would reconnect by itself, outside the engine's control.
            c.port?.close()
            val reason = DisconnectReason(code = status, byLocal = localDisconnect.get(), detail = disconnectName(status))
            emit(GattEvent.Disconnected(reason))
        }

        override fun onServicesDiscovered(status: Int) {
            if (live()) queue.complete(OpKey.Discover, status)
        }

        override fun onMtuChanged(mtu: Int, status: Int) {
            if (!live()) return
            val old = if (status == GattCodes.GATT_SUCCESS) this@AndroidGattLink.mtu.getAndSet(mtu) else mtu
            val asked = queue.complete(OpKey.Mtu, status)
            // Android 14+ exchanges the MTU by itself; unasked changes of a live link go out as events.
            if (!asked && old != mtu && session.get() === c) emit(GattEvent.MtuChanged(mtu))
        }

        override fun onDescriptorWrite(ch: CharId, status: Int) {
            if (live()) queue.complete(OpKey.Descriptor(ch), status)
        }

        override fun onCharacteristicWrite(ch: CharId, status: Int) {
            if (live()) queue.complete(OpKey.Write(ch), status)
        }

        override fun onCharacteristicRead(ch: CharId, value: ByteArray, status: Int) {
            if (!live()) return
            // Set before completing: the reader takes it as soon as the queue lets go.
            readValue.set(value)
            if (!queue.complete(OpKey.Read(ch), status)) readValue.set(null)
        }

        override fun onCharacteristicChanged(ch: CharId, value: ByteArray) {
            if (live() && ch in notifying) emit(GattEvent.Notify(ch, value))
        }

        override fun onPhy(tx: Phy?, rx: Phy?, status: Int) {
            if (!live()) return
            if (status == GattCodes.GATT_SUCCESS && tx != null && rx != null) {
                emit(GattEvent.PhyChanged(tx, rx))
            } else {
                log("$addr: PHY report tx=$tx rx=$rx status ${gattStatusName(status)}")
            }
        }
    }

    private companion object {
        /** Room for a burst of notifications (an image ack storm) while a collector is busy. */
        const val EVENT_BUFFER = 1024

        fun codeOf(r: OpOutcome): Int? = when (r) {
            is OpOutcome.Done -> r.status
            is OpOutcome.NotStarted -> r.code
            OpOutcome.TimedOut, OpOutcome.Aborted -> null
        }

        fun describe(r: OpOutcome): String = when (r) {
            is OpOutcome.Done -> gattStatusName(r.status)
            is OpOutcome.NotStarted -> startCodeName(r.code)
            OpOutcome.TimedOut -> "no callback"
            OpOutcome.Aborted -> "link lost"
        }
    }
}
