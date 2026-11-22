package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.core.link.ConnPriority
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.DisconnectReason
import net.prototux.nothingeven.core.link.GattEvent
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.Phy
import net.prototux.nothingeven.core.link.PhyPref
import net.prototux.nothingeven.core.link.TuneStatus
import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus
import kotlin.time.Duration

/**
 * A [GattLink] to a simulated peripheral. Behaves like the platform adapters promise: status returned,
 * never thrown; a failed write never drops the link; only [GattEvent.Disconnected] reports link loss.
 */
class SimGattLink internal constructor(override val addr: BdAddr, private val central: SimBleCentral) : GattLink {
    private val env = central.world.env
    private val flow = MutableSharedFlow<GattEvent>(extraBufferCapacity = EVENT_BUFFER)
    private val seen = mutableListOf<GattEvent>()
    private var conn: SimConnection? = null

    override val events: Flow<GattEvent> = flow.asSharedFlow()

    /** Every event this link produced, including those emitted before anyone collected [events]. */
    suspend fun history(): List<GattEvent> = env.locked { seen.toList() }

    /** Sim-only: the effective ATT MTU, or null when not connected. */
    suspend fun mtu(): Int? = env.locked { conn?.mtu }

    override suspend fun connect(opts: ConnectOpts): ConnectResult {
        if (!central.adapterOn) return ConnectResult.AdapterUnavailable("simulated adapter is off")
        env.locked { conn }?.let { return ConnectResult.Connected(it.mtu) }
        for (attempt in 1..opts.attempts) {
            attempt(opts.attemptTimeout, opts.notify)?.let { return it }
            if (attempt < opts.attempts) delay(opts.retryDelay)
        }
        return ConnectResult.Failed(opts.attempts, null, "$addr not connectable (absent, asleep, blocked or busy)")
    }

    override suspend fun write(ch: CharId, data: ByteArray, mode: WriteMode): WriteStatus =
        env.locked { writeLocked(ch, data.copyOf()) }

    override suspend fun requestMtu(mtu: Int): Int = env.locked {
        val c = conn ?: return@locked SimTimings.DEFAULT_MTU
        if (!c.peripheral.faults.mtuRefused) {
            c.mtu = minOf(mtu, SimTimings.PEER_MTU).coerceAtLeast(SimTimings.DEFAULT_MTU)
            emit(GattEvent.MtuChanged(c.mtu))
        }
        c.mtu
    }

    /**
     * Always [TuneStatus.Applied]: the hint is accepted, but the G2 stays on 1M (`G2_BLE_PROTOCOL.md` §1.2,
     * "no 2M PHY update events"), reported asynchronously as the platforms do.
     */
    override fun tune(priority: ConnPriority, phy: PhyPref): TuneStatus {
        env.after(Duration.ZERO) { if (conn != null) emit(GattEvent.PhyChanged(Phy.Le1M, Phy.Le1M)) }
        return TuneStatus.Applied
    }

    override suspend fun disconnect() = env.locked {
        conn?.let { it.peripheral.drop(it, SimTimings.HCI_LOCAL_HOST_TERMINATED, byLocal = true, "local disconnect") }
        Unit
    }

    /** Sim-only GATT read (`GattLink` has no read yet, see docs/status.md "P1 interface requests"). */
    suspend fun read(ch: CharId): SimRead = env.locked {
        val c = conn ?: return@locked SimRead.Error(WriteStatus.NotConnected)
        if (ch !in c.peripheral.characteristics) return@locked SimRead.Error(WriteStatus.UnknownCharacteristic(ch))
        c.peripheral.onRead(ch)?.let { SimRead.Value(it) }
            ?: SimRead.Error(WriteStatus.Failed(GATT_READ_NOT_PERMITTED, "not readable"))
    }

    internal fun emit(event: GattEvent) {
        seen += event
        if (!flow.tryEmit(event)) env.record(SimRecord.Dropped(env.now(), addr, null, DropReason.EventOverflow))
    }

    internal fun lost(reason: DisconnectReason) {
        conn = null
        emit(GattEvent.Disconnected(reason))
    }

    /** One attempt: waits up to [timeout] for the peripheral to become connectable. */
    private suspend fun attempt(timeout: Duration, notify: Set<CharId>): ConnectResult? {
        val deadline = env.now() + timeout
        while (true) {
            env.locked { establish(notify) }?.let { return it }
            if (env.now() >= deadline) return null
            delay(SimTimings.CONNECT_POLL)
        }
    }

    private fun establish(notify: Set<CharId>): ConnectResult? {
        val p = central.world.peripheral(addr)?.takeIf { it.connectable() } ?: return null
        val missing = notify - p.characteristics
        if (missing.isNotEmpty()) return ConnectResult.MissingCharacteristics(missing)
        val c = SimConnection(p, this, notify)
        conn = c
        emit(GattEvent.Connected)
        emit(GattEvent.PhyChanged(Phy.Le1M, Phy.Le1M))
        p.attach(c)
        return ConnectResult.Connected(c.mtu)
    }

    private fun writeLocked(ch: CharId, data: ByteArray): WriteStatus {
        val c = conn ?: return WriteStatus.NotConnected
        val p = c.peripheral
        if (ch !in p.characteristics) return WriteStatus.UnknownCharacteristic(ch)
        val max = c.mtu - SimTimings.ATT_OVERHEAD
        if (data.size > max) return WriteStatus.TooLong(data.size, max)
        if (p.faults.writeErrors > 0) {
            p.faults.writeErrors--
            return WriteStatus.Failed(p.faults.writeErrorCode, "injected write error")
        }
        if (p.faults.blocked(env.now())) {
            // The local stack accepted the packet; the body-block ate it on air (expectbugs report §2 fix 2).
            env.record(SimRecord.Dropped(env.now(), addr, null, DropReason.SignalLoss))
            return WriteStatus.Ok
        }
        p.onWrite(c, ch, data)
        return WriteStatus.Ok
    }

    private companion object {
        const val EVENT_BUFFER = 1024

        /** ATT error 0x02 Read Not Permitted. */
        const val GATT_READ_NOT_PERMITTED = 0x02
    }
}

/** Result of [SimGattLink.read]. */
sealed interface SimRead {
    class Value(val bytes: ByteArray) : SimRead

    data class Error(val status: WriteStatus) : SimRead
}
