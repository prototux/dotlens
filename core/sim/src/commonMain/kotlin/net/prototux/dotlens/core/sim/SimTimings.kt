package net.prototux.nothingeven.core.sim

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Link and firmware timings of the simulated G2. Ack latencies are the medians of `G2_BLE_PROTOCOL.md` §9
 * (last fragment to `e0-00` ack); the sim uses fixed values so tests are deterministic.
 */
data class SimTimings(
    /** §9: launch was 70-525 ms over two single samples; the midpoint is used. Unverified as a median. */
    val launchAck: Duration = 300.milliseconds,
    /** §9: image-push median 176 ms (117-180). */
    val imageAck: Duration = 176.milliseconds,
    /** §9: text-update median 62 ms (35-404). */
    val textAck: Duration = 62.milliseconds,
    /** §9: rebuild median 86 ms (40-160). */
    val rebuildAck: Duration = 86.milliseconds,
    /** §9: shutdown 55-62 ms. */
    val shutdownAck: Duration = 58.milliseconds,
    /** §9: keepalive median 54 ms (36-94). */
    val keepaliveAck: Duration = 54.milliseconds,
    /** Native services (`80`, `09`, `01`, ...): no measurement in §9; taken as the keepalive latency. Unverified. */
    val nativeAck: Duration = 54.milliseconds,
    /**
     * expectbugs report §2 fix 11: the teleprompter session ends after ~22 s without traffic. Applied to every
     * EvenHub page here, which is an assumption (unverified on hardware). Null disables it.
     */
    val hubSessionTimeout: Duration? = 22.seconds,
) {
    companion object {
        /** §1.2: the phone requests 247 and the glasses answer 517; the effective MTU is the smaller one. */
        const val PEER_MTU = 517

        /** ATT default before any exchange (Bluetooth Core Vol 3 Part F §3.2.8). */
        const val DEFAULT_MTU = 23

        /** ATT header bytes taken from the MTU by every write and notification. */
        const val ATT_OVERHEAD = 3

        /** §1.2: supervision timeout 5000 ms at connect, 6000 ms after the ramp; the longer is modelled. */
        val SUPERVISION_TIMEOUT: Duration = 6.seconds

        /** How often a pending connect attempt re-checks whether the peripheral became reachable. */
        val CONNECT_POLL: Duration = 100.milliseconds

        /** How often a running scan re-checks for new advertisers. */
        val SCAN_POLL: Duration = 500.milliseconds

        /** HCI reasons (Bluetooth Core Vol 1 Part F): 0x08 connection timeout, 0x13 remote user, 0x16 local host. */
        const val HCI_CONNECTION_TIMEOUT = 0x08
        const val HCI_REMOTE_USER_TERMINATED = 0x13
        const val HCI_LOCAL_HOST_TERMINATED = 0x16
    }
}
