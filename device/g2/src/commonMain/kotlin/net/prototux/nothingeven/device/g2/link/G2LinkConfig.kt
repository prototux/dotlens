package net.prototux.nothingeven.device.g2.link

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.ConnPriority
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.HeartbeatBeat
import net.prototux.nothingeven.core.link.HeartbeatKind
import net.prototux.nothingeven.core.link.HeartbeatPlan
import net.prototux.nothingeven.core.link.LinkId
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.core.link.LinkPolicy
import net.prototux.nothingeven.core.link.PhyPref
import net.prototux.nothingeven.core.link.ProbeKind
import net.prototux.nothingeven.core.link.ProbePlan
import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.protocol.G2Gatt

/** The two G2 links. The right lens is primary: all display, input, init and settings (`G2_BLE_PROTOCOL.md` §1.1). */
object G2Links {
    val LEFT = LinkId("L")
    val RIGHT = LinkId("R")

    fun id(lens: Lens): LinkId = if (lens == Lens.Left) LEFT else RIGHT

    fun lens(id: LinkId): Lens? = when (id) {
        LEFT -> Lens.Left
        RIGHT -> Lens.Right
        else -> null
    }
}

object G2Heartbeats {
    /** `e0-20 f1=12`, acked, while an EvenHub page is up: its ack is the Hub slot's liveness signal (fix 12). */
    val HUB_KEEPALIVE = HeartbeatKind("evenhub.keepalive")

    /**
     * The same `e0-20 f1=12` in Native mode, not waiting for an ack: while it is quiet the firmware drops the
     * EvenHub session and refuses SID 0x01 dashboard pushes (`PROTOCOL_NATIVE.md` §2.2; v1 `session.py`
     * `_hub_keepalive_loop`, `wait_ack=False`). Decision I31; unverified on hardware with this app.
     */
    val HUB_SESSION = HeartbeatKind("evenhub.session_keepalive")

    /** `80` BASE_CONNECT_HEART_BEAT, the official per-lens sync keepalive. */
    val SYNC = HeartbeatKind("dev_config.heartbeat")
}

object G2Probes {
    /** Hub mode: an acked text re-push to a live container (PLAN §2.2 fix 12; g2cc's probe). */
    val HUB_TEXT = ProbeKind("evenhub.text_repush")

    /**
     * Native mode: a time sync (`80-20` type 0x80), acked on `80-00` in the official prelude (`G2_BLE_PROTOCOL.md`
     * §4 step 3) with the msgId echoed (§3). Not the basic-info request: §10 reads its reply's f2 as a glasses
     * counter, so its answer may never match. PLAN fix 12 wants the probe chosen from the acked requests in
     * capture C1; until then this is the candidate, unverified on hardware as a liveness signal.
     */
    val TIME_SYNC = ProbeKind("dev_config.time_sync")
}

/** The G2 values for the generic link engine (PLAN §2.2 fixes 1-4, 6, 12, 13, 15, 17). */
object G2LinkConfig {
    /** The official app asks for 247 (`G2_BLE_PROTOCOL.md` §1.2). */
    const val REQUEST_MTU = 247

    /** The largest AA packet plus the 3-byte ATT header must fit (fix 1). */
    const val MIN_MTU = AaFrame.MAX_PACKET_LEN + 3

    /**
     * Gap between ATT writes on one lens (fix 6). Official fragments are a median 14 ms apart, minimum < 1 ms
     * (§9), so this sits in between. Unverified on hardware with this app.
     */
    val PACKET_GAP = 10.milliseconds

    /** EvenHub keepalive period, page up or not (§9: 5.000 s, n=38). */
    val HUB_KEEPALIVE_PERIOD = 5.seconds

    /** Sync keepalive per lens (§9: 15.00 s) and the L -> R stagger (§9: ~2 s). */
    val SYNC_PERIOD = 15.seconds
    val SYNC_STAGGER = 2.seconds

    // The microphone stream (…6402) is subscribed on both lenses: v1 found the same packets on each (docs/AUDIO.md).
    val connect = ConnectOpts(notify = setOf(G2Gatt.MAIN_NOTIFY, G2Gatt.FILE_NOTIFY, G2Gatt.AUDIO_NOTIFY))

    val policy = LinkPolicy(
        connect = connect,
        requestMtu = REQUEST_MTU,
        minMtu = MIN_MTU,
        // g2cc fix 2: BALANCED, not LOW_POWER. Fix 3: 2M is only a hint; captures show the G2 on 1M.
        priority = ConnPriority.Balanced,
        phy = PhyPref.Le2M,
        packetGap = PACKET_GAP,
        initSteps = G2Steps.INIT,
        reviveSteps = G2Steps.REVIVE,
    )

    val heartbeat = HeartbeatPlan(
        listOf(
            // Same period and link in both modes, so a mode change keeps the 5 s cadence on the shared grid (I7).
            HeartbeatBeat(G2Heartbeats.HUB_KEEPALIVE, G2Links.RIGHT, HUB_KEEPALIVE_PERIOD, mode = LinkMode.Hub),
            HeartbeatBeat(G2Heartbeats.HUB_SESSION, G2Links.RIGHT, HUB_KEEPALIVE_PERIOD, mode = LinkMode.Native),
            HeartbeatBeat(G2Heartbeats.SYNC, G2Links.LEFT, SYNC_PERIOD),
            HeartbeatBeat(G2Heartbeats.SYNC, G2Links.RIGHT, SYNC_PERIOD, offset = SYNC_STAGGER),
        ),
    )

    /**
     * g2cc's 6 bad ticks of 3 s before probing (the ProbePlan defaults), on the right lens only. The left lens is
     * judged by its GATT link and heartbeat writes alone (I110): on fw 2.4.0.24 it answers auth itself but its
     * time sync comes back on the right link, and only the master (right) lens sends service replies
     * (`PROTOCOL_NATIVE.md` §0.2); G2CC and MentraOS run no ack watchdog on it either.
     */
    val probe = ProbePlan(
        mapOf(LinkMode.Hub to G2Probes.HUB_TEXT, LinkMode.Native to G2Probes.TIME_SYNC),
        unwatched = setOf(G2Links.LEFT),
    )
}
