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
import net.prototux.nothingeven.device.g2.ring.RingHealth

/**
 * The R1 command protocol on `bae80012`/`bae80013`, checked like the ring checks it ([RingWire]): a fragment
 * whose batch id is not the CRC-32C (MSB) of its frame is answered with a transport error, a request whose
 * inner checksum or layout is wrong is ignored (stricter than openCFW's note that stock ingress skips the inner
 * CRC, so a driver mistake cannot pass), and nothing is answered before a pairAuth with the phone-role byte or
 * while another app holds the session. Answers carry status ack and the request's seq; deviceStatus is
 * `[battery, state 2 (not charging), 1, 0...]` (openCFW §5.1), deviceInfo two 16-byte slots (app firmware,
 * hardware), a metric without a stored record is not answered. Runs under the sim lock.
 */
internal class RingCommandService(
    private val ring: SimPeripheral,
    private val firmware: String,
    private val battery: () -> Int = { 80 },
) {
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
        // The driver's assembler only joins the fragments; every check below is the sim's own.
        val frame = when (val a = assemblers.getOrPut(conn) { RingAssembler() }.feed(fragment)) {
            RingAssembly.Pending -> return
            is RingAssembly.Corrupt -> return note("corrupt fragment: ${a.reason}")
            is RingAssembly.Complete -> a.frame
        }
        val batch = (0..3).fold(0L) { acc, b -> acc or ((fragment[1 + b].toLong() and 0xFF) shl (8 * b)) }
        if (RingWire.batchOf(frame) != batch) {
            ring.notifyAfter(conn, RingGatt.NOTIFY, listOf(RingWire.transportError()), REPLY_LATENCY)
            return note("batch id is not the CRC-32C (MSB) of the frame: transport error")
        }
        val r = RingWire.request(frame) ?: return note("malformed request or bad phone→ring checksum, ignored")
        if (heldElsewhere) return note("request ${r.module}/${r.command}/${r.sub} not answered: another app holds the session")
        val isPairAuth = r.module == SYSTEM && r.command == 0 && r.sub == PAIR_AUTH
        if (isPairAuth && r.data.firstOrNull()?.toInt() != PHONE_ROLE) return note("pairAuth without the phone role, not answered")
        if (isPairAuth) sessions += conn
        if (conn !in sessions) return note("request ${r.module}/${r.command}/${r.sub} not answered: no pairAuth yet")
        val data = answer(r) ?: return note("request ${r.module}/${r.command}/${r.sub} not modelled")
        val chunk = (conn.mtu - SimTimings.ATT_OVERHEAD - RingFragments.HEADER_LEN).coerceAtLeast(1)
        ring.notifyAfter(conn, RingGatt.NOTIFY, RingWire.answer(r.module, r.seq, STATUS_ACK, r.command, r.sub, data, chunk), REPLY_LATENCY)
    }

    private fun answer(r: RingWire.Request): ByteArray? = when (r.module) {
        SYSTEM -> if (r.command != 0) null else when (r.sub) {
            PAIR_AUTH -> ByteArray(0)
            DEVICE_STATUS -> byteArrayOf(battery().toByte(), NOT_CHARGING, 1, 0, 0, 0, 0)
            DEVICE_INFO -> slot(firmware) + slot(HARDWARE)
            else -> null
        }
        HEALTH -> if (r.sub == RingHealth.HEALTH_SUB_DAILY) records[r.command]?.copyOf() else null
        else -> null
    }

    private fun slot(text: String): ByteArray = text.encodeToByteArray().copyOf(SLOT)

    private fun note(text: String) = ring.env.record(SimRecord.Note(ring.env.now(), ring.addr, "ring: $text"))

    private companion object {
        /** Sim-only: the ring's answer time is unknown. */
        val REPLY_LATENCY = 40.milliseconds

        const val SYSTEM = 1
        const val HEALTH = 2
        const val DEVICE_STATUS = 1
        const val DEVICE_INFO = 2
        const val PAIR_AUTH = 8
        const val PHONE_ROLE = 1
        const val STATUS_ACK = 3
        const val NOT_CHARGING: Byte = 2
        const val SLOT = 16

        /** openCFW's hardware slot string (B210 platform identity). */
        const val HARDWARE = "603MV1.9.3"
    }
}
