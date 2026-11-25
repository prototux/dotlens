package net.prototux.nothingeven.core.sim

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * `0d-01` sync_info announcements in the shapes captured on stock firmware (G2CC PROBE_V2_LOG_EXCERPT,
 * `PROTOCOL_NATIVE.md` §11): `{f1=1 OS_NOTIFY_SYNC_INFO, f3=dataMsg{f1 bg, f2 fg}}`, no magic. Which event sends
 * which shape is inferred; that foregroundAppID is absent or 3 and never 224 (EvenHub) is what the captures show.
 */
internal object SyncInfo {
    /** Around a Hub launch and the dashboard toggle: dataMsg empty. */
    val HUB_LAUNCH = hex("08011a00")

    /** Wear change: bg 1, fg absent. */
    val WEAR = hex("08011a020801")

    /** Head-up: bg 1, fg 3. */
    val HEAD_UP = hex("08011a0408011003")

    val AFTER_LAUNCH: Duration = 150.milliseconds

    fun reply(payload: ByteArray, after: Duration) = Reply(G2Svc.notify(G2Svc.SYNC_INFO), payload, after)

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}
