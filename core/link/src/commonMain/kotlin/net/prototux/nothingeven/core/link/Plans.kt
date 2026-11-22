package net.prototux.nothingeven.core.link

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One periodic heartbeat on one link. [offset] staggers beats of the same period (G2: `80-00` L at 0 s,
 * R at +2 s, `G2_BLE_PROTOCOL.md` §9). [mode] null means the beat runs in both modes.
 */
data class HeartbeatBeat(
    val kind: HeartbeatKind,
    val link: LinkId,
    val period: Duration,
    val offset: Duration = Duration.ZERO,
    val mode: LinkMode? = null,
) {
    init {
        require(period.isPositive()) { "heartbeat period must be positive" }
        require(!offset.isNegative()) { "heartbeat offset must not be negative" }
    }

    fun activeIn(m: LinkMode): Boolean = mode == null || mode == m
}

data class HeartbeatPlan(val beats: List<HeartbeatBeat>) {
    fun beatsFor(mode: LinkMode): List<HeartbeatBeat> = beats.filter { it.activeIn(mode) }

    companion object {
        val NONE = HeartbeatPlan(emptyList())
    }
}

/**
 * Watchdog (fix 12). A tick is bad when an ack has been outstanding for longer than [tick], or a frame
 * cancelled while waiting for its ack (a request timeout) was issued longer ago than that with no ack since.
 * After [badThreshold] consecutive bad ticks the engine probes with the [kinds] entry for the current mode;
 * no ack within [timeout] means the slot is dead and recovery starts. Defaults are g2cc's 6 x 3 s,
 * unverified on hardware with this app.
 */
data class ProbePlan(
    val kinds: Map<LinkMode, ProbeKind>,
    val tick: Duration = 3.seconds,
    val badThreshold: Int = 6,
    val timeout: Duration = 3.seconds,
) {
    init {
        require(tick.isPositive() && timeout.isPositive()) { "tick and timeout must be positive" }
        require(badThreshold >= 1) { "badThreshold must be >= 1" }
    }
}
