package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.BdAddr

/**
 * The connection-time prelude of `G2_BLE_PROTOCOL.md` §4: auth, capability, time sync (`80`),
 * display trigger (`81`), commit (`20`), the unknown `30` step and R1 registration (`91`, and v1's `80` command 6).
 * Request layouts follow v1 `protocol/SystemMsgs.kt` and `V2.kt` (`Init`).
 */
internal class PreludeService(private val fw: G2Firmware) {
    private val timings get() = fw.timings

    /**
     * The `80` service as hardware test 1 saw it on fw 2.4.0.24 (bundle `link-metrics.jsonl`, all 70 left
     * connections): the left lens answers its auth itself and the right link echoes it; its time sync is answered
     * on the right link only; every sync heartbeat, to either lens, is answered with its msgId on both links.
     */
    fun devSettings(req: Request): List<Reply> = when (req.command) {
        AUTH -> {
            fw.update { it.copy(authenticated = it.authenticated + req.lens) }
            // §4 step 1: `80-00` ack, then `80-01 {f1=1}`.
            val ack = fw.ack(req)
            listOf(ack, Reply(G2Svc.notify(G2Svc.DEV_SETTINGS), PbWriter().varint(1, 1).toByteArray(), timings.nativeAck)) +
                listOfNotNull(if (req.lens == Lens.Left) ack.on(Lens.Right) else null)
        }
        TIME_SYNC -> {
            req.fields.message(TIME_SYNC_FIELD)?.let { t ->
                val sync = TimeSync(t.varint(1) ?: 0L, (t.varint(2) ?: 0L).toInt())
                fw.update { it.copy(timeSync = sync) }
            }
            listOf(fw.ack(req).let { if (req.lens == Lens.Left) it.on(Lens.Right) else it })
        }
        SYNC_TRIGGER ->
            if (fw.keepaliveWedged) {
                fw.drop(req.peer, req.service, DropReason.KeepaliveWedged)
            } else {
                val ack = fw.ack(req, timings.keepaliveAck)
                listOf(ack, ack.on(if (req.lens == Lens.Left) Lens.Right else Lens.Left))
            }
        CAPABILITY -> listOf(fw.ack(req))
        RING_CONNECT_INFO -> ringConnectInfo(req)
        else -> fw.unmodelled(req)
    }

    fun handle(req: Request): List<Reply> = when (req.sid) {
        // §4 step 13: `81-00 {f1=78}`; whether f2 echoes the msgId is not recorded, the sim echoes it.
        G2Svc.DISPLAY_TRIGGER -> listOf(fw.ack(req, type = DISPLAY_TRIGGER_REPLY))
        // §4 step 14: `20-00 {f1=65365}` for each of the two commits.
        G2Svc.COMMIT -> listOf(fw.ack(req, type = COMMIT_REPLY))
        // §4 step 9: `30-01 {f1=1}` + `30-00`.
        G2Svc.INIT_30 -> listOf(
            Reply(G2Svc.notify(G2Svc.INIT_30), PbWriter().varint(1, 1).toByteArray(), timings.nativeAck),
            fw.ack(req),
        )
        G2Svc.RING_RELAY -> registerRing(req)
        else -> fw.unmodelled(req)
    }

    /** §4 step 11; layout per v1 `SystemMsgs.ringRegister` (experimental): `f3 = {f1 = MAC reversed, f2 = 1}`. */
    private fun registerRing(req: Request): List<Reply> {
        storeRing(req, req.fields.message(3)?.bytes(1), "91-20")
        return listOf(fw.ack(req))
    }

    /**
     * RING_CONNECT_INFO as v1 `session.register_ring` sent it: `f5 RingInfo {f1 connectRing, f2 MAC little-endian}`
     * (I20). Whether the real firmware acks it is unverified on hardware; the sim acks, as v1 expected.
     */
    private fun ringConnectInfo(req: Request): List<Reply> {
        val info = req.fields.message(RING_INFO_FIELD)
        // proto3 omits connectRing = false, so only an explicit true registers.
        if (info != null && info.varint(1) != 1L) fw.update { it.copy(ring = null) } else storeRing(req, info?.bytes(2), "80-20 cmd 6")
        return listOf(fw.ack(req))
    }

    private fun storeRing(req: Request, mac: ByteArray?, what: String) {
        if (mac == null || mac.size != MAC_LEN) {
            fw.note(req.peer, "$what without a 6-byte MAC")
            return
        }
        val text = mac.reversed().joinToString(":") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        fw.update { it.copy(ring = BdAddr.parse(text)) }
    }

    private companion object {
        const val CAPABILITY = 5
        const val RING_CONNECT_INFO = 6
        const val RING_INFO_FIELD = 5
        const val AUTH = 4
        const val SYNC_TRIGGER = 14
        const val TIME_SYNC = 0x80
        const val TIME_SYNC_FIELD = 128
        const val DISPLAY_TRIGGER_REPLY = 78
        const val COMMIT_REPLY = 65365
        const val MAC_LEN = 6
    }
}
