package net.prototux.nothingeven.core.link

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Per-device link rules; the device module (e.g. :device:g2) supplies the values. */
data class LinkPolicy(
    val connect: ConnectOpts,
    /** MTU asked for after connect (G2: 247, `G2_BLE_PROTOCOL.md` §1.2). */
    val requestMtu: Int,
    /** Below this the largest frame does not fit: retry [mtuRetries] times, then [LinkState.Error] (fix 1). */
    val minMtu: Int,
    val mtuRetries: Int = 1,
    val priority: ConnPriority = ConnPriority.Balanced,
    val phy: PhyPref = PhyPref.Le2M,
    /** Minimum gap between two ATT writes on one link (fix 6). */
    val packetGap: Duration = Duration.ZERO,
    /** Minimum gap between the end of one frame (ack or last write) and the next frame on that link. */
    val frameGap: Duration = Duration.ZERO,
    /** At least this long between two recoveries of one link (fix 13; g2cc value, unverified on hardware). */
    val recoveryMinInterval: Duration = DEFAULT_RECOVERY_MIN_INTERVAL,
    /** Run after the first successful negotiation (the device's handshake, fix 10). */
    val initSteps: List<ReviveStep> = emptyList(),
    /** A failed init is retried through rate-limited recovery this often before [LinkState.Error]. Our value. */
    val initRetries: Int = 2,
    /** Run after every reconnect instead of a teardown (fix 15). */
    val reviveSteps: Map<LinkMode, List<ReviveStep>> = emptyMap(),
) {
    init {
        require(minMtu in MIN_ATT_MTU..requestMtu) { "need $MIN_ATT_MTU <= minMtu <= requestMtu, was $minMtu/$requestMtu" }
        require(mtuRetries >= 0) { "mtuRetries must be >= 0" }
        require(initRetries >= 0) { "initRetries must be >= 0" }
        require(!packetGap.isNegative() && !frameGap.isNegative()) { "gaps must not be negative" }
    }

    companion object {
        const val MIN_ATT_MTU = 23
        val DEFAULT_RECOVERY_MIN_INTERVAL = 10.seconds
    }
}
