package net.prototux.nothingeven.platform.android.link

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkState

/** What the persistent notification and the UI say about the glasses link. */
enum class LinkPhase { Starting, NotPaired, Connecting, Connected, PartlyConnected, Recovering, NeedsAttention, Failed }

data class LinkSummary(val phase: LinkPhase, val detail: String? = null) {
    companion object {
        private val UP = setOf(LinkState.Ready, LinkState.Probing)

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

/**
 * Whether the CPU must stay awake (g2cc fix 11: under Doze, coroutine delays of a bare foreground service
 * stretched a 10 s cadence to 13-28 s). Held in every state whose timers matter: heartbeats and the
 * watchdog (Ready, Probing), setup steps (Connecting..Reviving) and the recovery rate limit (Recovering).
 * Not in Idle or Error, where nothing is scheduled.
 */
fun needsWakeLock(links: Map<Lens, LinkState>): Boolean =
    links.values.any { it != LinkState.Idle && it != LinkState.Error }
