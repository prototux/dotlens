package net.prototux.nothingeven.ui.home

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkState

/** One word for the user per link, and one for the pair of lenses. */
enum class Connection(val label: String) {
    NotPaired("Not paired"),
    Disconnected("Disconnected"),
    Connecting("Connecting"),
    Connected("Connected"),
    Error("Needs attention"),
}

object LinkSummary {
    fun of(state: LinkState?): Connection = when (state) {
        null, LinkState.Idle -> Connection.Disconnected
        LinkState.Connecting, LinkState.Negotiating, LinkState.Reviving, LinkState.Recovering -> Connection.Connecting
        // A probe runs on a live link; writes still flow (LinkState.Probing).
        LinkState.Ready, LinkState.Probing -> Connection.Connected
        LinkState.Error -> Connection.Error
    }

    /** Worst lens wins, except that both lenses must be up to count as connected. */
    fun ofGlasses(paired: Boolean, links: Map<Lens, LinkState>): Connection {
        if (!paired) return Connection.NotPaired
        val each = Lens.entries.map { of(links[it]) }
        return when {
            Connection.Error in each -> Connection.Error
            each.all { it == Connection.Connected } -> Connection.Connected
            each.any { it == Connection.Connecting || it == Connection.Connected } -> Connection.Connecting
            else -> Connection.Disconnected
        }
    }
}
