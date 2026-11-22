package net.prototux.nothingeven.platform.android.link

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkState

/** What the persistent notification and the UI say about the glasses link. */
enum class LinkPhase { Starting, NotPaired, Connecting, Connected, PartlyConnected, Recovering, NeedsAttention, Failed }

data class LinkSummary(val phase: LinkPhase, val detail: String? = null) {
    companion object {
        /** One phase for both lenses; an [LinkState.Error] lens wins because only the user can clear it. */
        fun of(links: Map<Lens, LinkState>): LinkSummary {
            val states = links.values
            return when {
                states.isEmpty() || states.all { it == LinkState.Idle } -> LinkSummary(LinkPhase.Starting)
                LinkState.Error in states -> LinkSummary(LinkPhase.NeedsAttention, lensesIn(links) { it == LinkState.Error })
                states.all { it in UP } -> LinkSummary(LinkPhase.Connected)
                states.any { it in UP } -> LinkSummary(LinkPhase.PartlyConnected, lensesIn(links) { it in UP })
                LinkState.Recovering in states -> LinkSummary(LinkPhase.Recovering)
                else -> LinkSummary(LinkPhase.Connecting)
            }
        }

        private fun lensesIn(links: Map<Lens, LinkState>, pick: (LinkState) -> Boolean): String =
            links.filterValues(pick).keys.sorted().joinToString(", ") { it.name.lowercase() }
    }
}

/** How long the CPU must stay awake for the link's timers (g2cc fix 11; decision I32). */
enum class WakeNeed {
    /** Idle or Error everywhere: nothing is scheduled. */
    None,

    /** A lens is up (heartbeats, watchdog) or in a setup step (Negotiating, Reviving): until that ends. */
    Held,

    /**
     * Every active lens is Connecting or Recovering: only for [LinkSupervisor.RECONNECT_AWAKE]. The engine retries
     * forever, so glasses that are off or out of range would otherwise keep the CPU awake all night.
     */
    Bounded,
}

/**
 * Under Doze, coroutine delays of a bare foreground service stretched a 10 s cadence to 13-28 s (g2cc fix 11),
 * so the lock is held while those timers matter. Outside [WakeNeed.Held] retries run when the phone wakes.
 */
fun wakeNeed(links: Map<Lens, LinkState>): WakeNeed {
    val states = links.values
    return when {
        states.any { it in UP || it == LinkState.Negotiating || it == LinkState.Reviving } -> WakeNeed.Held
        states.any { it == LinkState.Connecting || it == LinkState.Recovering } -> WakeNeed.Bounded
        else -> WakeNeed.None
    }
}

private val UP = setOf(LinkState.Ready, LinkState.Probing)
