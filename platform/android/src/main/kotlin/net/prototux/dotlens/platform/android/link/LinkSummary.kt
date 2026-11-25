package net.prototux.nothingeven.platform.android.link

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkState

/** What the persistent notification and the UI say about the glasses link. */
enum class LinkPhase { Starting, NotPaired, Connecting, Connected, PartlyConnected, Recovering, NeedsAttention, Failed }

/** [ring] is the ring link's state while a ring is kept alongside the glasses, null otherwise. */
data class LinkSummary(val phase: LinkPhase, val detail: String? = null, val ring: LinkState? = null) {
    companion object {
        /** One phase for both lenses; an [LinkState.Error] lens wins because only the user can clear it. */
        fun of(links: Map<Lens, LinkState>, ring: LinkState? = null): LinkSummary {
            val states = links.values
            val glasses = when {
                states.isEmpty() || states.all { it == LinkState.Idle } -> LinkSummary(LinkPhase.Starting)
                LinkState.Error in states -> LinkSummary(LinkPhase.NeedsAttention, lensesIn(links) { it == LinkState.Error })
                states.all { it in UP } -> LinkSummary(LinkPhase.Connected)
                states.any { it in UP } -> LinkSummary(LinkPhase.PartlyConnected, lensesIn(links) { it in UP })
                LinkState.Recovering in states -> LinkSummary(LinkPhase.Recovering)
                else -> LinkSummary(LinkPhase.Connecting)
            }
            return glasses.copy(ring = ring)
        }

        fun of(links: KeptLinks): LinkSummary = of(links.glasses, links.ring)

        private fun lensesIn(links: Map<Lens, LinkState>, pick: (LinkState) -> Boolean): String =
            links.filterValues(pick).keys.sorted().joinToString(", ") { it.name.lowercase() }
    }
}
