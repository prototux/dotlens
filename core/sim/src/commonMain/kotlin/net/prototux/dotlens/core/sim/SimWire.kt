package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.frame.Reassembler
import net.prototux.nothingeven.device.g2.frame.Reassembly

/*
 * The only file that touches the AA framing of :device:g2 (`G2_BLE_PROTOCOL.md` §2, §2.1). The sim reuses
 * the driver's codec rather than a copy, so a framing bug shows up as a failed exchange in sim tests,
 * and the capture vectors in :device:g2 pin the codec itself.
 *
 * The sim names a message by its "service": header bytes 6 and 7 as `(sid shl 8) or flags`, the `80-01`
 * notation of the protocol docs (see G2Svc).
 */

/** One complete AA message after reassembly. [crcOk] is false for a corrupt message (bad CRC, lost packet). */
internal class AaMessage(val service: Int, val payload: ByteArray, val crcOk: Boolean)

internal object SimWire {
    /** Payload bytes per AA packet the firmware sends (`G2_BLE_PROTOCOL.md` §2.1: ~232 B at MTU 247). */
    const val CHUNK = 232

    fun response(service: Int, payload: ByteArray, seq: Int): List<ByteArray> =
        encode(service, payload, seq, AaFrame.TYPE_RSP)

    /** Phone-side framing, for tests and scenario scripts that talk to the sim directly. */
    fun command(service: Int, payload: ByteArray, seq: Int): List<ByteArray> =
        encode(service, payload, seq, AaFrame.TYPE_CMD)

    private fun encode(service: Int, payload: ByteArray, seq: Int, type: Int): List<ByteArray> =
        AaFrame.encode(G2Svc.sid(service), payload, seq, flags = service and 0xFF, type = type, chunk = CHUNK)
}

/** Reassembles AA packets from one characteristic of one connection. */
internal class SimDeframer {
    private val reassembler = Reassembler()

    /** Null while a multi-packet message is incomplete or the bytes are not an AA packet. */
    fun feed(packet: ByteArray): AaMessage? = when (val r = reassembler.feed(packet)) {
        is Reassembly.Complete -> AaMessage(service(r.message.sid, r.message.flags), r.message.payload, crcOk = true)
        Reassembly.Pending -> null
        // The packet that completed (or broke) the message still carries its header.
        is Reassembly.Corrupt -> if (isAaHeader(packet)) AaMessage(service(packet), ByteArray(0), crcOk = false) else null
    }

    private fun isAaHeader(p: ByteArray) = p.size >= AaFrame.HEADER_LEN && (p[0].toInt() and 0xFF) == AaFrame.MAGIC

    private fun service(p: ByteArray) = service(p[6].toInt() and 0xFF, p[7].toInt() and 0xFF)

    private fun service(sid: Int, flags: Int) = (sid shl 8) or flags
}
