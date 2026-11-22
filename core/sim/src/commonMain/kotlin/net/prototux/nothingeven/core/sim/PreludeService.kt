package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.core.link.BdAddr

/**
 * The connection-time prelude of `G2_BLE_PROTOCOL.md` §4: auth, capability, time sync (`80`),
 * display trigger (`81`), commit (`20`), the unknown `30` step and R1 registration (`91`).
 * Request layouts follow v1 `protocol/SystemMsgs.kt` and `V2.kt` (`Init`).
 */
internal class PreludeService(private val fw: G2Firmware) {
    private val timings get() = fw.timings

    fun devSettings(req: Request): List<Reply> = when (req.command) {
        AUTH -> {
            fw.update { it.copy(authenticated = it.authenticated + req.lens) }
            // §4 step 1: `80-00` ack, then `80-01 {f1=1}`.
            listOf(fw.ack(req), Reply(G2Svc.notify(G2Svc.DEV_SETTINGS), PbWriter().varint(1, 1).toByteArray(), timings.nativeAck))
        }
        TIME_SYNC -> {
            req.fields.message(TIME_SYNC_FIELD)?.let { t ->
                val sync = TimeSync(t.varint(1) ?: 0L, (t.varint(2) ?: 0L).toInt())
                fw.update { it.copy(timeSync = sync) }
            }
            listOf(fw.ack(req))
        }
        SYNC_TRIGGER ->
            if (fw.keepaliveWedged) fw.drop(req.peer, req.service, DropReason.KeepaliveWedged)
            else listOf(fw.ack(req, timings.keepaliveAck))
        CAPABILITY -> listOf(fw.ack(req))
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
        val mac = req.fields.message(3)?.bytes(1)?.takeIf { it.size == MAC_LEN }
        if (mac == null) {
            fw.note(req.peer, "91-20 without a 6-byte MAC")
        } else {
            val text = mac.reversed().joinToString(":") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            fw.update { it.copy(ring = BdAddr.parse(text)) }
        }
        return listOf(fw.ack(req))
    }

    private companion object {
        const val CAPABILITY = 5
        const val AUTH = 4
        const val SYNC_TRIGGER = 14
        const val TIME_SYNC = 0x80
        const val TIME_SYNC_FIELD = 128
        const val DISPLAY_TRIGGER_REPLY = 78
        const val COMMIT_REPLY = 65365
        const val MAC_LEN = 6
    }
}
