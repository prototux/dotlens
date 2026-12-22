package net.prototux.dotlens.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.prototux.dotlens.core.data.db.teleprompt.ScriptRepository
import net.prototux.dotlens.core.features.teleprompt.TeleprompterFeature
import net.prototux.dotlens.ui.graph.AppSecrets
import net.prototux.dotlens.ui.graph.AppSessions
import net.prototux.dotlens.ui.graph.BriefBackend
import net.prototux.dotlens.ui.graph.ConversateBackend
import net.prototux.dotlens.ui.graph.NavigateBackend
import net.prototux.dotlens.ui.graph.QuickListBackend
import net.prototux.dotlens.ui.graph.TerminalBackend
import net.prototux.dotlens.ui.graph.NotesBackend
import net.prototux.dotlens.ui.graph.NativeApps
import net.prototux.dotlens.ui.graph.Outcome
import net.prototux.dotlens.ui.graph.Script
import net.prototux.dotlens.ui.graph.TelepromptBackend
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The P5 backends both apps wire. Transcribe keeps [NativeApps]'s default: there is no transcript store yet
 * (transcripts go to Notes), which its screen says; see docs/status.md P6.
 */
class LiveNativeApps(
    private val appSecrets: LiveAppSecrets,
    override val teleprompt: TelepromptBackend,
    override val sessions: AppSessions,
    override val notes: NotesBackend,
    override val conversate: ConversateBackend,
    override val navigate: NavigateBackend,
    override val quickList: QuickListBackend,
    override val terminal: TerminalBackend,
    override val brief: BriefBackend,
    scope: CoroutineScope,
) : NativeApps {
    override val secrets: AppSecrets get() = appSecrets

    init {
        scope.launch { appSecrets.refresh() }
    }
}

/**
 * Teleprompt's scripts in the database (`script`) and the running session's feature; [import] needs a file
 * picker neither app has yet.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveTeleprompt(
    private val repo: ScriptRepository,
    sessions: StateFlow<GlassesSession?>,
    scope: CoroutineScope,
    private val clock: () -> Instant = { Clock.System.now() },
) : TelepromptBackend {
    private val feature: StateFlow<TeleprompterFeature?> =
        sessions.map { it?.apps?.teleprompter }.stateIn(scope, SharingStarted.Eagerly, null)

    override val scripts: StateFlow<List<Script>> = repo.recent(LIMIT)
        .map { list -> list.map { Script(it.id.toString(), it.title, it.body, it.updated) } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val showing: StateFlow<String?> = feature
        .flatMapLatest { f -> f?.showing?.map { it?.title } ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    override suspend fun save(script: Script): Outcome {
        val id = script.id
        if (id == null) repo.add(script.title, script.text, clock()) else repo.update(id.toLongOrNull() ?: return unknown(id), script.title, script.text, clock())
        return Outcome.Ok()
    }

    override suspend fun delete(id: String): Outcome {
        repo.delete(id.toLongOrNull() ?: return unknown(id))
        return Outcome.Ok()
    }

    override suspend fun import(): Outcome = Outcome.Unsupported("no file picker in this build yet")

    override suspend fun start(id: String): Outcome {
        val f = feature.value ?: return Outcome.Failed("the glasses are not connected")
        return if (f.start(id.toLongOrNull() ?: return unknown(id))) Outcome.Ok() else Outcome.Failed("Teleprompt is not running on the glasses")
    }

    override suspend fun stop(): Outcome {
        val f = feature.value ?: return Outcome.Failed("the glasses are not connected")
        return if (f.stop()) Outcome.Ok() else Outcome.Failed("Teleprompt is not running on the glasses")
    }

    private fun unknown(id: String) = Outcome.Failed("no script $id")

    private companion object {
        const val LIMIT = 200L
    }
}
