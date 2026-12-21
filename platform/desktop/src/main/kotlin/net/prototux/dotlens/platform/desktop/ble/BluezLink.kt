package net.prototux.dotlens.platform.desktop.ble

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.CharId
import net.prototux.dotlens.core.link.ConnPriority
import net.prototux.dotlens.core.link.ConnectOpts
import net.prototux.dotlens.core.link.ConnectResult
import net.prototux.dotlens.core.link.DisconnectReason
import net.prototux.dotlens.core.link.GattEvent
import net.prototux.dotlens.core.link.GattLink
import net.prototux.dotlens.core.link.PhyPref
import net.prototux.dotlens.core.link.ReadResult
import net.prototux.dotlens.core.link.TuneStatus
import net.prototux.dotlens.core.link.WriteMode
import net.prototux.dotlens.core.link.WriteStatus
import java.lang.System.Logger.Level
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration

/**
 * One BlueZ device as a [GattLink].
 *
 * BlueZ differences from Android, handled here:
 * - no autoConnect: [ConnectOpts.attempts] x [ConnectOpts.retryDelay] direct connects instead (fix 4);
 * - an unbonded device object is dropped by BlueZ shortly after it disconnects (main.conf `TemporaryTimeout`,
 *   30 s by default), so a reconnect to a cached address may first need a short discovery for that address;
 * - BlueZ exchanges the MTU itself during connect; [requestMtu] only reports the result;
 * - no connection priority or PHY control: [tune] reports [TuneStatus.Unsupported].
 *
 * [GattEvent.Connected] is emitted once a connect has fully succeeded (services resolved, notifications on);
 * [GattEvent.Disconnected] exactly once when a connected link drops. A failed attempt emits neither.
 */
internal class BluezLink(
    override val addr: BdAddr,
    private val bus: BluezBus,
    private val adapters: Adapters,
    private val discovery: Discovery,
    private val io: CoroutineContext,
) : GattLink, AutoCloseable {

    /** The characteristics of a connected link; non-null exactly while connected. */
    private class Session(val device: String, val chars: Map<CharId, String>)

    private val _events = MutableSharedFlow<GattEvent>(extraBufferCapacity = EVENT_BUFFER)
    override val events: Flow<GattEvent> = _events.asSharedFlow()

    @Volatile private var device: String? = null
    @Volatile private var notifying: Map<String, CharId> = emptyMap()
    private val session = AtomicReference<Session?>(null)
    private val deviceProps = MutableStateFlow<Props>(emptyMap())
    private val mtu = AtomicInteger(ATT_DEFAULT_MTU)
    private val localDisconnect = AtomicBoolean(false)
    private val warnedAutoConnect = AtomicBoolean(false)
    private val warnedTune = AtomicBoolean(false)

    private val subscription = bus.subscribe(Listener())

    override suspend fun connect(opts: ConnectOpts): ConnectResult {
        session.get()?.let { return ConnectResult.Connected(mtu.get()) }
        if (opts.autoConnect && warnedAutoConnect.compareAndSet(false, true)) {
            log.log(Level.INFO, "$addr: autoConnect has no BlueZ equivalent; using ${opts.attempts} direct attempts")
        }
        var lastFailure = "no attempt made"
        for (attempt in 1..opts.attempts) {
            val adapter = when (val a = blocking { adapters.resolve() }) {
                is AdapterLookup.Found -> a.path
                is AdapterLookup.Unavailable -> return ConnectResult.AdapterUnavailable(a.detail)
            }
            when (val r = attempt(adapter, opts)) {
                is Attempt.Done -> return r.result
                is Attempt.Retry -> {
                    lastFailure = r.detail
                    log.log(Level.INFO, "$addr: connect attempt $attempt/${opts.attempts} failed: ${r.detail}")
                    if (attempt < opts.attempts) delay(opts.retryDelay)
                }
            }
        }
        return ConnectResult.Failed(opts.attempts, code = null, detail = lastFailure)
    }

    private sealed interface Attempt {
        data class Done(val result: ConnectResult) : Attempt
        data class Retry(val detail: String) : Attempt
    }

    private suspend fun attempt(adapter: String, opts: ConnectOpts): Attempt {
        localDisconnect.set(false)
        val known = try {
            blocking { bus.managedObjects() }.devicePath(adapter, addr)
        } catch (e: BluezError) {
            return Attempt.Retry("listing BlueZ objects failed: ${e.message}")
        }
        val path = known
            ?: discover(adapter, opts.attemptTimeout)
            ?: return Attempt.Retry("not seen by BlueZ within ${opts.attemptTimeout}")
        return try {
            connectDevice(path, opts)
        } catch (e: BluezError) {
            dropAfterFailure(path)
            Attempt.Retry(e.message.orEmpty())
        }
    }

    private suspend fun connectDevice(path: String, opts: ConnectOpts): Attempt {
        watchDevice(path)
        val resolved = withTimeoutOrNull(opts.attemptTimeout) {
            blocking { connectTolerant(path) }
            deviceProps.first { it.bool("ServicesResolved") == true }
        }
        if (resolved == null) {
            dropAfterFailure(path)
            return Attempt.Retry("no connection with resolved services within ${opts.attemptTimeout}")
        }
        val chars = gattTable(blocking { bus.managedObjects() }, path)
        val missing = opts.notify - chars.keys
        if (missing.isNotEmpty()) {
            dropAfterFailure(path)
            return Attempt.Done(ConnectResult.MissingCharacteristics(missing))
        }
        // Mapped before StartNotify so a notification arriving right after it is not lost.
        notifying = opts.notify.associateBy { chars.getValue(it) }
        for (ch in opts.notify) blocking { bus.startNotify(chars.getValue(ch)) }
        mtu.set(readMtu(chars.values))
        session.set(Session(path, chars))
        // A drop before the line above found no session to end, so nobody reported it.
        if (deviceProps.value.let { it.bool("Connected") == false || it.bool("ServicesResolved") != true }) {
            session.set(null)
            dropAfterFailure(path)
            return Attempt.Retry("link dropped during setup")
        }
        emit(GattEvent.Connected)
        return Attempt.Done(ConnectResult.Connected(mtu.get()))
    }

    /** Starts merging signals for [path] into [deviceProps], then seeds it; signal values win over the read. */
    private suspend fun watchDevice(path: String) {
        deviceProps.value = emptyMap()
        device = path
        val current = blocking { bus.properties(path, Bluez.DEVICE) }
        deviceProps.update { current + it }
    }

    private fun connectTolerant(path: String) {
        try {
            bus.connect(path)
        } catch (e: BluezError) {
            if (e.name != Bluez.ERR_ALREADY_CONNECTED) throw e
        }
    }

    private suspend fun discover(adapter: String, timeout: Duration): String? = try {
        withTimeoutOrNull(timeout) {
            discovery.updates(adapter)
                .first { u -> !u.removed && u.props.string("Address")?.let { BdAddr.parse(it) } == addr }
                .path
        }
    } catch (e: BluetoothUnavailableException) {
        log.log(Level.WARNING, "$addr: ${e.detail}")
        null
    }

    /**
     * The MTU BlueZ negotiated, from the characteristic `MTU` property (bluez >= 5.62, unverified on the
     * BlueZ versions in use). Without it the ATT default is returned, so the engine's MTU guard fails loudly
     * instead of the v1 behaviour of assuming 247.
     */
    private suspend fun readMtu(charPaths: Collection<String>): Int {
        val path = charPaths.firstOrNull() ?: return ATT_DEFAULT_MTU
        val value = try {
            blocking { bus.properties(path, Bluez.GATT_CHAR) }.int("MTU")
        } catch (e: BluezError) {
            log.log(Level.WARNING, "$addr: reading MTU failed: ${e.message}")
            null
        }
        if (value == null) log.log(Level.WARNING, "$addr: BlueZ exposes no MTU property; reporting $ATT_DEFAULT_MTU")
        return value ?: ATT_DEFAULT_MTU
    }

    override suspend fun write(ch: CharId, data: ByteArray, mode: WriteMode): WriteStatus {
        val s = session.get() ?: return WriteStatus.NotConnected
        val path = s.chars[ch] ?: return WriteStatus.UnknownCharacteristic(ch)
        val max = maxWriteLength(mtu.get(), mode)
        if (data.size > max) return WriteStatus.TooLong(data.size, max)
        return try {
            blocking { bus.writeValue(path, data, withResponse = mode == WriteMode.WithResponse) }
            WriteStatus.Ok
        } catch (e: BluezError) {
            writeStatusOf(e, data.size, max).also { log.log(Level.DEBUG, "$addr: write to $ch: $it") }
        }
    }

    /** bluetoothd queues GATT requests per device itself, so a read needs no queue here. */
    override suspend fun read(ch: CharId): ReadResult {
        val s = session.get() ?: return ReadResult.Failed(WriteStatus.NotConnected)
        val path = s.chars[ch] ?: return ReadResult.Failed(WriteStatus.UnknownCharacteristic(ch))
        return try {
            ReadResult.Value(blocking { bus.readValue(path) })
        } catch (e: BluezError) {
            ReadResult.Failed(readStatusOf(e)).also { log.log(Level.DEBUG, "$addr: read of $ch: ${it.status}") }
        }
    }

    override suspend fun requestMtu(mtu: Int): Int? {
        val s = session.get() ?: return null
        val effective = readMtu(s.chars.values)
        if (session.get() !== s) return null
        this.mtu.set(effective)
        if (effective < mtu) log.log(Level.INFO, "$addr: BlueZ negotiates the MTU itself: asked $mtu, in effect $effective")
        return effective
    }

    override fun tune(priority: ConnPriority, phy: PhyPref): TuneStatus {
        if (warnedTune.compareAndSet(false, true)) {
            log.log(Level.INFO, "$addr: connection priority and PHY are unsupported on BlueZ (asked $priority, $phy)")
        }
        return TuneStatus.Unsupported
    }

    /**
     * Ends the session before asking BlueZ: bluetoothd sends `Connected=false` only after the Disconnect reply
     * (property signals go out when it is idle), and a [connect] in between must not reuse the dying link.
     */
    override suspend fun disconnect() {
        localDisconnect.set(true)
        linkLost("local disconnect")
        val path = device ?: return
        try {
            blocking { bus.disconnect(path) }
        } catch (e: BluezError) {
            if (e.name != Bluez.ERR_NOT_CONNECTED) log.log(Level.WARNING, "$addr: Disconnect failed: ${e.message}")
        }
    }

    override fun close() = subscription.close()

    /** Best effort after a failed attempt, so BlueZ does not keep a half-open link; failures are only logged. */
    private suspend fun dropAfterFailure(path: String) {
        notifying = emptyMap()
        try {
            blocking { bus.disconnect(path) }
        } catch (e: BluezError) {
            log.log(Level.DEBUG, "$addr: Disconnect after failed attempt: ${e.message}")
        }
    }

    private fun linkLost(detail: String) {
        session.getAndSet(null) ?: return
        notifying = emptyMap()
        emit(GattEvent.Disconnected(DisconnectReason(code = null, byLocal = localDisconnect.get(), detail = detail)))
    }

    private fun emit(event: GattEvent) {
        if (!_events.tryEmit(event)) log.log(Level.WARNING, "$addr: event buffer full, dropped $event")
    }

    private suspend fun <T> blocking(block: () -> T): T = runInterruptible(io, block)

    private inner class Listener : BusListener {
        override fun propertiesChanged(path: String, iface: String, changed: Props) {
            when (iface) {
                Bluez.DEVICE -> if (path == device) {
                    deviceProps.update { it + changed }
                    if (changed.bool("Connected") == false) linkLost("BlueZ reported Connected=false")
                }
                Bluez.GATT_CHAR -> characteristicChanged(path, changed)
            }
        }

        override fun interfacesRemoved(path: String, interfaces: List<String>) {
            if (path == device && Bluez.DEVICE in interfaces) {
                deviceProps.value = emptyMap()
                linkLost("BlueZ removed the device object")
            }
        }

        private fun characteristicChanged(path: String, changed: Props) {
            changed.bytes("Value")?.let { value -> notifying[path]?.let { emit(GattEvent.Notify(it, value)) } }
            val s = session.get() ?: return
            val newMtu = changed.int("MTU") ?: return
            if (path.startsWith("${s.device}/") && mtu.getAndSet(newMtu) != newMtu) emit(GattEvent.MtuChanged(newMtu))
        }
    }

    private companion object {
        /** Room for a burst of notifications (an image ack storm) while a collector is busy. */
        const val EVENT_BUFFER = 1024
        val log: System.Logger = System.getLogger("dotlens.bluez")
    }
}
