package net.prototux.nothingeven.service

import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.platform.android.link.MicForeground
import net.prototux.nothingeven.platform.android.link.WakePolicy
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.live.GlassesSession

/**
 * Implemented by the Application (the hand-wired AppGraph): the sessions [LinkService] runs. A new value
 * replaces the running session (mode or pairing changed); null while the backend cannot run.
 */
interface GlassesHost {
    val sessions: StateFlow<GlassesSession?>

    /** The CPU wake lock policy of the links (decision D26). */
    val wakePolicy: WakePolicy

    /** The phone-mic capture switches the service's `microphone` foreground type through this. */
    val micForeground: MicForeground

    /** A copy of the kept link metrics in Downloads (decision I38). */
    suspend fun exportLinkMetrics(): Outcome
}
