package net.prototux.nothingeven.core.sim.ring

import kotlin.time.Duration.Companion.milliseconds
import net.prototux.nothingeven.core.sim.RingGatt
import net.prototux.nothingeven.core.sim.SimConnection
import net.prototux.nothingeven.core.sim.SimPeripheral
import net.prototux.nothingeven.core.sim.SimRecord
import net.prototux.nothingeven.core.sim.SimTimings
import net.prototux.nothingeven.device.g2.ring.RingAssembler
import net.prototux.nothingeven.device.g2.ring.RingAssembly
import net.prototux.nothingeven.device.g2.ring.RingFragments
import net.prototux.nothingeven.device.g2.ring.RingFrame
import net.prototux.nothingeven.device.g2.ring.RingHealth

/**
 * The R1 command protocol on `bae80012`/`bae80013` (`RING.md` Framing and Commands), as far as it is known:
 * framing comes from :device:g2 (I13), the answers are built here. Modelling choices, all unverified on
 * hardware: nothing is answered before pairAuth or while another app holds the session; answers carry
 * status ack and the request's seq; deviceStatus is answered with no data (its layout is unknown), deviceInfo
 * with the firmware string only; a metric without a stored record is not answered. Runs under the sim lock.
 */
internal class RingCommandService(private val ring: SimPeripheral, private val firmware: String) {
    private val assemblers = mutableMapOf<SimConnection, RingAssembler>()
    private val sessions = mutableSetOf<SimConnection>()
    private val records = mutableMapOf<Int, ByteArray>()

    /** Another app on the phone holds the command session: writes go nowhere (`RING.md`). */
    var heldElsewhere = false

    fun setRecord(metric: Int, payload: ByteArray) {
        records[metric] = payload.copyOf()
    }

    fun forget(conn: SimConnection) {
        assemblers -= conn
        sessions -= conn
    }

    fun onWrite(conn: SimConnection, fragment: ByteArray) {
        val frame = when (val a = assemblers.getOrPut(conn) { RingAssembler() }.feed(fragment)) {
            RingAssembly.Pending -> return
            is RingAssembly.Corrupt -> return note("corrupt fragment: ${a.reason}")
            is RingAssembly.Complete -> a.frame
        }
        val request = when (val p = RingFrame.parse(frame)) {
            is RingFrame.Parsed.NotRing -> return note("not a ring frame: ${p.reason}")
            is RingFrame.Parsed.Frame -> if (p.crcOk) p.frame else return note("bad inner CRC, ignored")
        }
        if (heldElsewhere) return note("$request not answered: another app holds the session")
        val isPairAuth = request.module == RingFrame.MODULE_SYSTEM && request.command == RingFrame.CMD_PAIR_AUTH
        if (isPairAuth) sessions += conn
        if (conn !in sessions) return note("$request not answered: no pairAuth yet")
        val data = answer(request) ?: return note("$request not modelled")
        reply(conn, request, data)
    }

    private fun answer(r: RingFrame): ByteArray? = when (r.module) {
        RingFrame.MODULE_SYSTEM -> when (r.command) {
            RingFrame.CMD_PAIR_AUTH, RingFrame.CMD_DEVICE_STATUS -> ByteArray(0)
            RingFrame.CMD_DEVICE_INFO -> firmware.encodeToByteArray()
            else -> null
        }
        RingFrame.MODULE_HEALTH -> if (r.sub == RingHealth.HEALTH_SUB_DAILY) records[r.command]?.copyOf() else null
        else -> null
    }

    private fun reply(conn: SimConnection, request: RingFrame, data: ByteArray) {
        val frame = RingFrame(request.module, request.command, request.sub, RingFrame.STATUS_ACK, request.seq, data).encode()
        val chunk = (conn.mtu - SimTimings.ATT_OVERHEAD - RingFragments.HEADER_LEN).coerceAtLeast(1)
        ring.notifyAfter(conn, RingGatt.NOTIFY, RingFragments.split(frame, chunk), REPLY_LATENCY)
    }

    private fun note(text: String) = ring.env.record(SimRecord.Note(ring.env.now(), ring.addr, "ring: $text"))

    private companion object {
        /** Sim-only: the ring's answer time is unknown. */
        val REPLY_LATENCY = 40.milliseconds
    }
}
