package net.prototux.dotlens.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import net.prototux.dotlens.core.features.navigate.NavigateStatus
import net.prototux.dotlens.ui.graph.AppSessions
import net.prototux.dotlens.ui.graph.Outcome
import net.prototux.dotlens.ui.graph.SessionApp

/**
 * [AppSessions] on the current glasses session's P5 features (the same `sessions` flow as [LiveTeleprompt]).
 * Running state comes from each feature's own flow, so a session started from the glasses shows too.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveSessions(sessions: StateFlow<GlassesSession?>, scope: CoroutineScope) : AppSessions {
    private val apps: StateFlow<NativeFeatures?> = sessions.map { it?.apps }.stateIn(scope, SharingStarted.Eagerly, null)

    override val running: StateFlow<Set<SessionApp>> = apps
        .flatMapLatest { a -> a?.let(::runningOf) ?: flowOf(emptySet()) }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    override suspend fun start(app: SessionApp): Outcome {
        val a = apps.value ?: return NOT_CONNECTED
        val sent = when (app) {
            SessionApp.Conversate -> a.conversate.start()
            SessionApp.Translate -> a.translate.start()
            SessionApp.Transcribe -> a.transcribe.start()
            SessionApp.Brief -> a.brief.start()
            SessionApp.Teleprompt, SessionApp.Navigate ->
                return Outcome.Unsupported("${app.label} starts from its own screen (it needs a script or a destination)")
        }
        return if (sent) Outcome.Ok() else notRunning(app)
    }

    override suspend fun stop(app: SessionApp): Outcome {
        val a = apps.value ?: return NOT_CONNECTED
        val sent = when (app) {
            SessionApp.Conversate -> a.conversate.stop()
            SessionApp.Translate -> a.translate.stop()
            SessionApp.Transcribe -> a.transcribe.stop()
            SessionApp.Brief -> a.brief.stop()
            SessionApp.Teleprompt -> a.teleprompter.stop()
            SessionApp.Navigate -> true.also { a.navigate.stop() }
        }
        return if (sent) Outcome.Ok() else notRunning(app)
    }

    private fun runningOf(a: NativeFeatures): Flow<Set<SessionApp>> = combine(copies(a), a.brief.state.map { it.running }) { apps, brief ->
        if (brief) apps + SessionApp.Brief else apps
    }

    /** The apps that run on the firmware's own screens. */
    private fun copies(a: NativeFeatures): Flow<Set<SessionApp>> = combine(
        a.conversate.state.map { it.running },
        a.translate.pair.map { it != null },
        a.transcribe.session.map { it != null },
        a.teleprompter.showing.map { it != null },
        a.navigate.status.map { it is NavigateStatus.Planning || it is NavigateStatus.Guiding },
    ) { conversate, translate, transcribe, teleprompt, navigate ->
        buildSet {
            if (conversate) add(SessionApp.Conversate)
            if (translate) add(SessionApp.Translate)
            if (transcribe) add(SessionApp.Transcribe)
            if (teleprompt) add(SessionApp.Teleprompt)
            if (navigate) add(SessionApp.Navigate)
        }
    }

    private fun notRunning(app: SessionApp) = Outcome.Failed("${app.label} is not running on the glasses")

    private companion object {
        val NOT_CONNECTED = Outcome.Failed("the glasses are not connected")
    }
}
