package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.core.link.DisconnectReason
import net.prototux.nothingeven.core.link.GattEvent
import kotlin.time.Duration
import kotlin.uuid.Uuid

/**
 * A simulated BLE peripheral: its characteristics, its connections and its link faults.
 * Subclasses implement the device behaviour; everything here runs under the [SimEnv] lock.
 */
abstract class SimPeripheral internal constructor(internal val world: SimWorld, val addr: BdAddr) {
    abstract val name: String
    internal abstract val characteristics: Set<CharId>
    internal open val advertisedServices: Set<Uuid> = emptySet()

    /**
     * Connections the device accepts at once. The R1 serves one central (`RING.md` "One central at a time");
     * one per G2 lens is an assumption (unverified on hardware). A peripheral at its limit stops advertising.
     */
    internal open val maxCentrals: Int = 1

    internal val connections = mutableListOf<SimConnection>()
    internal val faults = PeripheralFaults()
    internal val env: SimEnv get() = world.env

    internal abstract fun onWrite(conn: SimConnection, ch: CharId, data: ByteArray)

    /** Value of a readable characteristic, or null when [ch] is not readable. */
    internal open fun onRead(ch: CharId): ByteArray? = null

    internal open fun onConnected(conn: SimConnection) {}

    internal open fun onDisconnected(conn: SimConnection) {}

    /** Asleep, powered down or otherwise silent; the base class only knows about link faults. */
    internal open fun reachable(): Boolean = !faults.blocked(env.now())

    internal fun connectable(): Boolean = reachable() && connections.size < maxCentrals

    internal fun advert(): Advert? =
        if (connectable()) Advert(addr, name, ADVERT_RSSI, advertisedServices) else null

    internal fun attach(conn: SimConnection) {
        connections += conn
        env.record(SimRecord.Note(env.now(), addr, "connected"))
        onConnected(conn)
    }

    /** Ends [conn]; [code] is the HCI reason the central sees. */
    internal fun drop(conn: SimConnection, code: Int, byLocal: Boolean, detail: String) {
        if (!conn.alive) return
        conn.alive = false
        connections -= conn
        env.record(SimRecord.Note(env.now(), addr, "disconnected: $detail"))
        onDisconnected(conn)
        conn.link.lost(DisconnectReason(code, byLocal, detail))
    }

    internal fun dropAll(code: Int, detail: String) = connections.toList().forEach { drop(it, code, false, detail) }

    /** Sends [packets] in order as notifications on [conn] after [delay], if the connection is still up then. */
    internal fun notifyAfter(conn: SimConnection, ch: CharId, packets: List<ByteArray>, delay: Duration) {
        env.after(delay) { packets.forEach { conn.deliver(ch, it) } }
    }

    private companion object {
        const val ADVERT_RSSI = -55
    }
}

internal class PeripheralFaults {
    var blockedUntil: Duration = Duration.ZERO
    var writeErrors = 0
    var writeErrorCode: Int? = null
    var mtuRefused = false

    fun blocked(now: Duration): Boolean = now < blockedUntil
}

/** One central's connection to a [SimPeripheral]. */
internal class SimConnection(val peripheral: SimPeripheral, val link: SimGattLink, val subscribed: Set<CharId>) {
    var mtu = SimTimings.DEFAULT_MTU
    var alive = true

    fun deliver(ch: CharId, bytes: ByteArray) {
        if (!alive) return
        val env = peripheral.env
        val drop = when {
            ch !in subscribed -> DropReason.NotSubscribed
            peripheral.faults.blocked(env.now()) -> DropReason.SignalLoss
            else -> null
        }
        if (drop != null) {
            env.record(SimRecord.Dropped(env.now(), peripheral.addr, null, drop))
            return
        }
        // Bluetooth Core Vol 3 Part F §3.4.7.1: a notification carries at most ATT_MTU-3 octets of the value.
        val max = mtu - SimTimings.ATT_OVERHEAD
        if (bytes.size > max) env.record(SimRecord.Note(env.now(), peripheral.addr, "notify truncated ${bytes.size}->$max"))
        link.emit(GattEvent.Notify(ch, if (bytes.size > max) bytes.copyOf(max) else bytes))
    }
}
