package net.prototux.dotlens.ui.graph

import kotlinx.coroutines.flow.StateFlow

/**
 * The glasses apps that run a session the phone can see (Home's "ongoing" cards, the Apps hub). Teleprompt and
 * Navigate need a script or a destination, so they start from their own screens; [AppSessions.start] refuses them.
 */
enum class SessionApp(val label: String, val startsFromHome: Boolean) {
    Conversate("Conversate", true),
    Translate("Translate", true),
    Transcribe("Transcribe", true),
    Brief("Live brief", true),
    Teleprompt("Teleprompt", false),
    Navigate("Navigate", false),
}

/** Starts and stops the session apps on the connected glasses. Never throws. */
interface AppSessions {
    /** The apps running a session now, on the current glasses session; empty while disconnected. */
    val running: StateFlow<Set<SessionApp>>

    /** [Outcome.Unsupported] for an app that is not [SessionApp.startsFromHome]. */
    suspend fun start(app: SessionApp): Outcome

    suspend fun stop(app: SessionApp): Outcome
}
