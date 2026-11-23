package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.core.link.BdAddr
import kotlin.time.Duration

/** One entry of the sim timeline ([SimEnv.log]). [peer] is the simulated device's address. */
sealed interface SimRecord {
    val at: Duration

    /** A complete request frame reached a peripheral. */
    data class Received(
        override val at: Duration,
        val peer: BdAddr,
        val service: Int,
        val command: Int?,
        val msgId: Int?,
        val size: Int,
    ) : SimRecord

    /** A reply or unsolicited frame was scheduled for delivery. */
    data class Sent(override val at: Duration, val peer: BdAddr, val service: Int, val size: Int) : SimRecord

    /** Something was discarded on purpose; see [DropReason] for the rule and its source. */
    data class Dropped(override val at: Duration, val peer: BdAddr, val service: Int?, val reason: DropReason) :
        SimRecord

    /** A request the sim acks generically because it has no model of that service. */
    data class Unmodelled(override val at: Duration, val peer: BdAddr, val service: Int, val command: Int?) :
        SimRecord

    /** Faults, link changes and scenario steps. */
    data class Note(override val at: Duration, val peer: BdAddr?, val text: String) : SimRecord
}

enum class DropReason {
    /** CRC-16 mismatch; what the firmware does is unverified on hardware, the sim drops silently. */
    BadCrc,

    /** Not a decodable AA frame or protobuf body. */
    Malformed,

    /** `G2_BLE_PROTOCOL.md` §3: a msgId above 255 is rejected silently and the app slot dropped. */
    MsgIdOverflow,

    /** A request before the lens was authenticated; unverified on hardware ([GlassesSimConfig.requireAuth]). */
    NotAuthenticated,

    /** `G2_BLE_PROTOCOL.md` §1.1, `PROTOCOL_NATIVE.md` §0.2: only the right lens answers services. */
    LeftLensIgnores,

    /** Lost to a body-block ([FaultInjector.signalLoss]). */
    SignalLoss,

    /** A notification on a characteristic the central did not subscribe to. */
    NotSubscribed,

    /** Keepalive ack withheld by the wedge fault ([FaultInjector.wedgeKeepaliveAcks]). */
    KeepaliveWedged,

    /** An Android notification while NOTIFICATION_CTRL has not turned notifications on (openCFW, hardware test 1). */
    NotificationsOff,

    /** An Android notification from an app the glasses' whitelist does not let through (openCFW). */
    NotOnWhitelist,

    /** Input with no EvenHub page up: the firmware handles it itself (`G2_BLE_PROTOCOL.md` §6.6). */
    NoHubPage,

    /** A link's event buffer was full; the collector is not keeping up. */
    EventOverflow,
}
