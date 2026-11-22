package net.prototux.nothingeven.service

import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.ui.graph.live.GlassesSession

/**
 * Implemented by the Application (the hand-wired AppGraph): the sessions [LinkService] runs. A new value
 * replaces the running session (mode or pairing changed); null while the backend cannot run.
 */
interface GlassesHost {
    val sessions: StateFlow<GlassesSession?>
}
