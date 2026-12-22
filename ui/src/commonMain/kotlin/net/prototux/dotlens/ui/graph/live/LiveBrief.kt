package net.prototux.dotlens.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import net.prototux.dotlens.core.features.brief.BriefAsk
import net.prototux.dotlens.core.features.brief.BriefState
import net.prototux.dotlens.ui.graph.BriefBackend
import net.prototux.dotlens.ui.graph.Outcome

/** [BriefBackend] on the current glasses session. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveBrief(private val sessions: StateFlow<GlassesSession?>, scope: CoroutineScope) : BriefBackend {
    override val state: StateFlow<BriefState> = sessions
        .flatMapLatest { it?.apps?.brief?.state ?: flowOf(BriefState()) }
        .stateIn(scope, SharingStarted.Eagerly, BriefState())

    override suspend fun ask(what: BriefAsk): Outcome =
        if (sessions.value?.apps?.brief?.ask(what) == true) Outcome.Ok() else Outcome.Failed("the live brief is not running")
}
