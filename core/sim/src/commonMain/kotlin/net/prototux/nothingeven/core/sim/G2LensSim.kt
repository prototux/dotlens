package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.CharId
import kotlin.time.Duration
import kotlin.uuid.Uuid

/**
 * One G2 lens: its GATT table, AA reassembly per connection and characteristic, and reply delivery.
 * The behaviour lives in the shared [G2Firmware]; `G2_BLE_PROTOCOL.md` §1.1: the right lens is primary,
 * the left one only takes the `80` sync traffic.
 */
class G2LensSim internal constructor(
    world: SimWorld,
    addr: BdAddr,
    val lens: Lens,
    override val name: String,
    private val firmware: G2Firmware,
) : SimPeripheral(world, addr) {
    override val characteristics: Set<CharId> = G2Gatt.ALL
    override val advertisedServices: Set<Uuid> = setOf(G2Gatt.SERVICE)

    private val deframers = mutableMapOf<Pair<SimConnection, CharId>, SimDeframer>()
    private var txSeq = 0

    override fun onWrite(conn: SimConnection, ch: CharId, data: ByteArray) {
        if (ch != G2Gatt.WRITE && ch != G2Gatt.FILE_WRITE) {
            env.record(SimRecord.Note(env.now(), addr, "write to non-writable $ch ignored"))
            return
        }
        if (data.size < AA_HEADER || data[0] != AA_MAGIC) {
            env.record(SimRecord.Dropped(env.now(), addr, null, DropReason.Malformed))
            return
        }
        val msg = deframers.getOrPut(conn to ch) { SimDeframer() }.feed(data) ?: return
        if (!msg.crcOk) {
            env.record(SimRecord.Dropped(env.now(), addr, msg.service, DropReason.BadCrc))
            return
        }
        val replies = if (ch == G2Gatt.FILE_WRITE) firmware.handleFile(lens, addr, msg) else firmware.handle(lens, addr, msg)
        val (here, elsewhere) = replies.partition { it.lens == null || it.lens == lens }
        send(conn, here)
        elsewhere.groupBy { it.lens!! }.forEach { (other, r) -> firmware.relay(other, r) }
    }

    override fun onDisconnected(conn: SimConnection) {
        deframers.keys.removeAll { it.first == conn }
        firmware.linkLost(lens)
    }

    /** Frames and schedules [replies]; replies with the same latency keep their order. */
    internal fun send(conn: SimConnection, replies: List<Reply>) {
        replies.groupBy { it.after to it.ch }.forEach { (key, group) ->
            val packets = group.flatMap { r ->
                env.record(SimRecord.Sent(env.now(), addr, r.service, r.payload.size))
                SimWire.response(r.service, r.payload, nextSeq())
            }
            notifyAfter(conn, key.second, packets, key.first)
        }
    }

    /** Sends [replies] (with their delays) to every central connected to this lens. */
    internal fun sendAll(replies: List<Reply>) = connections.forEach { send(it, replies) }

    /** Sends an unsolicited frame to every central connected to this lens; false when none is. */
    internal fun push(service: Int, payload: ByteArray): Boolean {
        if (connections.isEmpty()) return false
        connections.forEach { send(it, listOf(Reply(service, payload, Duration.ZERO))) }
        return true
    }

    private fun nextSeq(): Int = txSeq.also { txSeq = (txSeq + 1) and 0xFF }

    private companion object {
        const val AA_HEADER = 8
        const val AA_MAGIC = 0xAA.toByte()
    }
}
