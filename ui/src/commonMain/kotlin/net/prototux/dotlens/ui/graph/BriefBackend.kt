package net.prototux.dotlens.ui.graph

import kotlinx.coroutines.flow.StateFlow
import net.prototux.dotlens.core.features.brief.BriefAsk
import net.prototux.dotlens.core.features.brief.BriefState

/** The live brief's running talk; it is started and stopped through [AppSessions]. */
interface BriefBackend {
    val state: StateFlow<BriefState>

    /** What a tap on the glasses asks for, from the phone. */
    suspend fun ask(what: BriefAsk): Outcome
}
