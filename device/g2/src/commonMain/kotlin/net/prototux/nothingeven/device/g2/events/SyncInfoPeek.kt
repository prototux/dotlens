package net.prototux.nothingeven.device.g2.events

import net.prototux.nothingeven.device.g2.frame.ProtoPeek
import net.prototux.nothingeven.device.g2.frame.toHex

/**
 * A `0d-01` sync_info announcement as it is on the wire: Wire decodes an absent foregroundAppID as 0, which
 * hides whether the glasses sent 0 or nothing, so the fields are read with their presence (I112).
 * Captured payloads: `08011a00` (dashboard toggle, both absent), `08011a020801` (bg 1), `08011a0408011003`
 * (bg 1, fg 3), `08011a0308fe1f` (bg 4094) (G2CC PROBE_V2_LOG_EXCERPT, `PROTOCOL_NATIVE.md` §11).
 */
internal object SyncInfoPeek {
    class Apps(val background: Long?, val foreground: Long?)

    private const val DATA_MSG = 3
    private const val BACKGROUND = 1
    private const val FOREGROUND = 2

    /** Null when the payload has no well-formed dataMsg; both ids null when dataMsg is empty. */
    fun apps(payload: ByteArray): Apps? {
        val data = ProtoPeek.lengthDelimited(payload, DATA_MSG) ?: return null
        val fields = ProtoPeek.topLevelVarints(data) ?: return null
        return Apps(fields[BACKGROUND], fields[FOREGROUND])
    }

    /** One log line: raw hex, then bg/fg with "absent" where the field is not on the wire. */
    fun describe(payload: ByteArray): String {
        val a = apps(payload)
        val ids = if (a == null) "no dataMsg" else "bg ${a.background ?: "absent"}, fg ${a.foreground ?: "absent"}"
        return "${payload.toHex()} ($ids)"
    }
}
