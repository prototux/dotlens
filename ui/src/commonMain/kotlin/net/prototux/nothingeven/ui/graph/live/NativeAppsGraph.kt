package net.prototux.nothingeven.ui.graph.live

import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.QuickListConfig
import net.prototux.nothingeven.core.data.db.AppDatabase
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.conversate.ConversateDeps
import net.prototux.nothingeven.core.features.conversate.ConversateFeature
import net.prototux.nothingeven.core.features.conversate.ConversateServices
import net.prototux.nothingeven.core.features.conversate.DbKnowledge
import net.prototux.nothingeven.core.features.conversate.DbSessionStore
import net.prototux.nothingeven.core.features.evenai.EvenAiDeps
import net.prototux.nothingeven.core.features.evenai.tools.AppActions
import net.prototux.nothingeven.core.features.evenai.tools.Navigator
import net.prototux.nothingeven.core.features.navigate.HandoffApp
import net.prototux.nothingeven.core.features.navigate.NavigateDeps
import net.prototux.nothingeven.core.features.navigate.NavigateFeature
import net.prototux.nothingeven.core.features.navigate.RecentStore
import net.prototux.nothingeven.core.features.notes.NotesBackends
import net.prototux.nothingeven.core.features.notes.NotesDeps
import net.prototux.nothingeven.core.features.notes.NotesFeature
import net.prototux.nothingeven.core.features.notes.UnsyncedNotes
import net.prototux.nothingeven.core.features.quicklist.QuickListBackends
import net.prototux.nothingeven.core.features.quicklist.QuickListDeps
import net.prototux.nothingeven.core.features.quicklist.QuickListFeature
import net.prototux.nothingeven.core.features.teleprompt.DbScriptLibrary
import net.prototux.nothingeven.core.features.teleprompt.TeleprompterDeps
import net.prototux.nothingeven.core.features.teleprompt.TeleprompterFeature
import net.prototux.nothingeven.core.features.terminal.TerminalDeps
import net.prototux.nothingeven.core.features.terminal.TerminalFeature
import net.prototux.nothingeven.core.features.transcribe.TranscribeDeps
import net.prototux.nothingeven.core.features.transcribe.TranscribeFeature
import net.prototux.nothingeven.core.features.translate.TranslateBackend
import net.prototux.nothingeven.core.features.translate.TranslateDeps
import net.prototux.nothingeven.core.features.translate.TranslateFeature
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.Providers
import net.prototux.nothingeven.core.providers.decision.DecisionModel
import net.prototux.nothingeven.core.providers.llm.LlmProvider
import net.prototux.nothingeven.core.providers.nav.GeocoderProvider
import net.prototux.nothingeven.core.providers.nav.NavProviders
import net.prototux.nothingeven.core.providers.nav.PositionSource
import net.prototux.nothingeven.core.providers.nav.TileDecoder
import net.prototux.nothingeven.core.providers.notes.LocalNotes
import net.prototux.nothingeven.core.providers.notes.NoteFolder
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.tasks.CalDavTasks
import net.prototux.nothingeven.core.providers.tasks.TaskBackend
import net.prototux.nothingeven.core.providers.tasks.caldav.DavConfig
import net.prototux.nothingeven.core.providers.terminal.TerminalServer
import net.prototux.nothingeven.core.providers.translate.TranslateProvider
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.TaskAppStatus
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.QuickListBackendId
import net.prototux.nothingeven.ui.model.TaskProviderApp

/** What the P5 apps need from the platform; each is null or empty where the platform has none. */
class NativePlatform(
    /** The phone or desktop microphone, used when the glasses send no audio. */
    val audioIn: AudioIn? = null,
    /** Map tiles to pixels (ImageIO on the desktop, BitmapFactory on Android); null: no map frames. */
    val tileDecoder: TileDecoder? = null,
    /** The live position for a `[navigation] location_source`. */
    val positions: (source: String) -> PositionSource? = { null },
    /** OsmAnd and CoMaps (Android). */
    val handoff: List<HandoffApp> = emptyList(),
    /** The phone's tasks app (`AndroidTaskProviders.backend`). */
    val androidTasks: ((provider: String, listId: Long?) -> TaskBackend?)? = null,
    /** Opens `[notes] folder` (SAF tree on Android, a directory on the desktop). */
    val noteFolder: (String) -> NoteFolder? = { null },
)

/** One session's P5 features: registered with the session's host, and what the screens talk to. */
class NativeFeatures(
    val conversate: ConversateFeature,
    val translate: TranslateFeature,
    val transcribe: TranscribeFeature,
    val teleprompter: TeleprompterFeature,
    val navigate: NavigateFeature,
    val quickList: QuickListFeature,
    val notes: NotesFeature,
    val terminal: TerminalFeature,
) {
    val all: List<Feature> get() = listOf(conversate, translate, transcribe, teleprompter, navigate, quickList, notes, terminal)

    /** Even AI's app tools on these features (QuickList, notes, Navigate); the others are not wired yet. */
    fun evenAiApps(): AppActions = AppActions(
        tasks = quickList.tasks,
        notes = notes.noteList,
        navigator = object : Navigator {
            override suspend fun start(destination: String, origin: String?): PortResult {
                navigate.navigateTo(destination)
                return PortResult.Ok
            }

            override suspend fun stop(): PortResult {
                navigate.stop()
                return PortResult.Ok
            }
        },
    )
}

/**
 * The P5 native apps both apps wire the same way (the P4 counterpart is [AssistantGraph]): each feature's
 * dependencies from config.toml, the SecretStore and the database, providers built when a session needs them
 * (so a Providers-screen edit applies to the next session), and [providers], the servers features find in their
 * context (Navigate's geocoder, router and tiles). One per app; [features] makes one set per glasses session.
 */
class NativeAppsGraph(
    private val config: StateFlow<AppConfig>,
    registry: ProviderRegistry,
    private val secrets: SecretStore,
    private val http: HttpFactory,
    private val db: AppDatabase,
    private val platform: NativePlatform,
    private val saveConfig: suspend ((AppConfig) -> AppConfig) -> Unit,
    private val utcOffset: (Instant) -> Duration,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val builder = ProviderBuilder(registry, secrets, http, log)
    private val quickListBackends =
        QuickListBackends(FeatureHttp(QuickListFeature.ID, http), secrets, db.quickList, platform.androidTasks)
    private val notesBackends =
        NotesBackends(FeatureHttp(NotesFeature.ID, http), secrets, db.notes, platform.noteFolder, pins = db.notePins)

    /** The user's notes back-end from `[notes]`, null when none is set up (the Notes screen's view of it). */
    suspend fun notesBackend() = notesBackends.build(config.value.notes)

    /** Why the notes back-end could not be opened (a lost folder grant, say), else null. */
    val notesProblem: StateFlow<String?> get() = notesBackends.problem

    /** The task back-end `[quicklist]` names, null when none is set up (the QuickList screen's view of it). */
    suspend fun quickListBackend(): TaskBackend? = quickListBackends.build(config.value.quicklist)

    /** The QuickList screen's "Test connection": one request to the CalDAV task list; [password] null: the stored one. */
    suspend fun testQuickListAccount(url: String, username: String, password: String?): ProviderResult<String> {
        val cfg = DavConfig(url, username.ifBlank { null }, password ?: secrets.get(QuickListConfig.CALDAV_PASSWORD), CALDAV_TEST_TIMEOUT)
        return CalDavTasks.create(cfg, FeatureHttp(QuickListFeature.ID, http)).use { it.testConnection() }
    }

    /** The even-terminal server of the `terminal` provider (D34), null when its URL or token is missing. */
    suspend fun terminalServer(): TerminalServer? = build("terminal", "even_terminal", TerminalFeature.ID, pick = false)

    /** Why Conversate's decision model [id] (`laya`, `jev`) cannot be built from its Providers form, null when it can. */
    suspend fun decisionProblem(id: String): String? =
        when (val b = builder.fromConfig(config.value, ProviderRef("decision", id), ConversateFeature.ID)) {
            is ProviderBuild.Ok -> null
            is ProviderBuild.Missing -> b.why
        }

    /** Navigate's place search (`[navigation] geocoder_url`, Nominatim). */
    fun geocoder(): GeocoderProvider? = providers.all(GeocoderProvider).firstOrNull()

    /** The QuickList screen; [backends] and the task apps are the platform's. */
    fun quickListScreen(
        backends: Set<QuickListBackendId>,
        taskApps: suspend () -> List<TaskAppStatus> = { emptyList() },
        askAccess: suspend (TaskProviderApp) -> Outcome = { Outcome.Unsupported("there are no task apps on this platform") },
    ) = LiveQuickList(::quickListBackend, backends, ::testQuickListAccount, taskApps, askAccess)

    /** The Conversate screen; readiness is asked again when the config or [secrets] (the stored ones) change. */
    fun conversateScreen(addTask: suspend (String) -> Outcome, secrets: Flow<Any?>, scope: CoroutineScope) = LiveConversate(
        db.knowledge, db.conversate, addTask, { decisionProblem(it.config) }, combine(config, secrets) { c, s -> c to s }, scope,
    )

    fun navigateScreen(sessions: StateFlow<GlassesSession?>, scope: CoroutineScope) =
        LiveNavigate(config, saveConfig, ::geocoder, sessions, platform.handoff.map { it.id }.toSet(), scope)

    fun terminalScreen() = LiveTerminal(::terminalServer)

    /**
     * The "Not synced" list (D40), one per app and shared by every session; the app runs [UnsyncedNotes.run]
     * with its connectivity in its own scope.
     */
    val unsynced = UnsyncedNotes(db.noteOutbox, { notesBackend() }, log = log)

    /** Navigate's servers, rebuilt when `[navigation]` changes. */
    val providers: Providers = object : Providers {
        @Volatile
        private var built: Pair<Any, ProviderSet>? = null

        override fun <P : Provider> all(kind: ProviderKind<P>): List<P> {
            val n = config.value.navigation
            val set = built?.takeIf { it.first == n }?.second
                ?: NavProviders.build(n, FeatureHttp(NavigateFeature.ID, http), platform.tileDecoder, log = log).also { built = n to it }
            return set.all(kind)
        }
    }

    fun features(): NativeFeatures {
        val quickList = QuickListFeature(QuickListDeps { quickListBackends.build(config.value.quicklist) })
        val notes = NotesFeature(
            NotesDeps(
                backend = { notesBackend() },
                audioIn = platform.audioIn,
                utcOffset = utcOffset,
                local = LocalNotes(db.notes),
                log = log,
                stt = { build("stt", "openai", NotesFeature.ID) },
                unsynced = unsynced,
            ),
        )
        val stt: suspend () -> SttProvider? = { build("stt", "openai", TranscribeFeature.ID) }
        return NativeFeatures(
            conversate = ConversateFeature(
                ConversateDeps(
                    services = { conversateServices() },
                    phoneMic = platform.audioIn,
                    store = DbSessionStore(db.conversate),
                    knowledge = DbKnowledge(db.knowledge),
                    quickList = quickList,
                    utcOffset = utcOffset,
                ),
            ),
            translate = TranslateFeature(
                TranslateDeps(platform.audioIn, { build("stt", "openai", TranslateFeature.ID) }) { backend ->
                    build("translate", if (backend == TranslateBackend.Llm) "llm" else "libretranslate", TranslateFeature.ID, pick = false)
                },
            ),
            transcribe = TranscribeFeature(TranscribeDeps(platform.audioIn, stt, notes, utcOffset)),
            teleprompter = TeleprompterFeature(
                TeleprompterDeps(DbScriptLibrary(db.scripts), platform.audioIn) { build("stt", "openai", TeleprompterFeature.ID) },
            ),
            navigate = NavigateFeature(
                NavigateDeps(platform.positions, platform.handoff, recents(), utcOffset),
            ),
            quickList = quickList,
            notes = notes,
            terminal = TerminalFeature(
                TerminalDeps(
                    server = { build<TerminalServer>("terminal", "even_terminal", TerminalFeature.ID, pick = false) },
                    stt = { build("stt", "openai", TerminalFeature.ID) },
                ),
            ),
        )
    }

    /** The decision model `[conversate] decision_model` names (none for `rules`), and the user's STT and LLM. */
    private suspend fun conversateServices(): ConversateServices {
        val model = config.value.conversate.decisionModel
        val decision = if (model == "rules") null else build<DecisionModel>("decision", model, ConversateFeature.ID, pick = false)
        return ConversateServices(
            stt = build("stt", "openai", ConversateFeature.ID),
            llm = build<LlmProvider>("llm", "openai", ConversateFeature.ID),
            decision = listOfNotNull(decision),
        )
    }

    private fun recents() = RecentStore { recent -> saveConfig { it.copy(navigation = it.navigation.withRecent(recent)) } }

    /**
     * The provider of [kind] the Providers screen selected ([pick]), else [id]; null when it is not configured
     * (nothing typed, or a required field missing: logged).
     */
    private suspend inline fun <reified P : Provider> build(kind: String, id: String, feature: FeatureId, pick: Boolean = true): P? {
        val c = config.value
        val ref = ProviderRef(kind, (if (pick) c.providerSettings().selected[kind] else null) ?: id)
        return when (val b = builder.fromConfig(c, ref, feature)) {
            is ProviderBuild.Ok -> b.provider as? P
            is ProviderBuild.Missing -> null.also { log("${feature.value}: ${b.why}") }
        }
    }

    override fun close() {
        quickListBackends.close()
        notesBackends.close()
        builder.close()
    }
}

private val CALDAV_TEST_TIMEOUT = 30.seconds

/** Even AI's dependencies with the session's app tools. */
internal fun EvenAiDeps.withApps(apps: AppActions) = EvenAiDeps(history, audioIn, audioOut, services, backends, apps, utcOffset)

/** Both sets, the dashboard's first. */
internal class CombinedProviders(private val first: Providers, private val second: Providers) : Providers {
    override fun <P : Provider> all(kind: ProviderKind<P>): List<P> = first.all(kind) + second.all(kind)
}
