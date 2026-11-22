package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.EvenAiPort
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.AudioOut
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.features.evenai.backend.AssistantBackend
import net.prototux.nothingeven.core.features.evenai.backend.LlmProvider
import net.prototux.nothingeven.core.features.evenai.history.HistoryPager
import net.prototux.nothingeven.core.features.evenai.history.HistoryStore
import net.prototux.nothingeven.core.features.evenai.history.MemoryHistoryStore
import net.prototux.nothingeven.core.features.evenai.tools.AppActions
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.Providers
import net.prototux.nothingeven.core.providers.search.SearchProvider
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.tts.TtsProvider
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The user's servers for one turn, picked from the configured providers by the app graph. */
class AssistantServices(
    val stt: SttProvider? = null,
    val llm: LlmProvider? = null,
    val tts: TtsProvider? = null,
    val search: SearchProvider? = null,
)

/** What a typed question reports, for the phone's test box (ui `Assistant.ask`). */
sealed interface AskProgress {
    data class Reply(val chunk: String) : AskProgress
    data class Step(val text: String) : AskProgress

    /** Last event; [error] null means answered. */
    data class Done(val error: String?, val onGlasses: Boolean) : AskProgress
}

/** Everything Even AI uses besides the glasses: the app graph builds it. */
class EvenAiDeps(
    val history: HistoryStore = MemoryHistoryStore(),
    val audioIn: AudioIn? = null,
    val audioOut: AudioOut? = null,
    val services: suspend (Providers) -> AssistantServices = { AssistantServices() },
    /** Backends other than the built-in pipeline (lapin from :core:providers, later offline). */
    val backends: Map<BackendChoice, AssistantBackend> = emptyMap(),
    val apps: AppActions = AppActions(),
    /** The platform's UTC offset at an instant (greeting, times on cards, the model's clock). */
    val utcOffset: (Instant) -> Duration = { Duration.ZERO },
)

/**
 * Even AI (PLAN §4b): the glasses' native assistant popup answered by the user's own servers. A wake-up
 * (long press, "Hey Even", the menu) opens the popup and starts a turn on the configured backend: our pipeline
 * (glasses mic -> energy gate -> STT -> voice intents or LLM with device tools -> streamed answer, optionally
 * spoken) or lapin, with a fallback when its server is down. Tool results become skill cards; the history is
 * saved and served to the glasses' history pages; the home screen gets local suggestions.
 */
class EvenAiFeature(private val deps: EvenAiDeps = EvenAiDeps()) : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(EvenAiPort)
    override val settings: SettingsSchema = EvenAiConfigs.schema

    @Volatile
    private var engine: EvenAiEngine? = null

    override suspend fun run(ctx: FeatureContext): Unit = coroutineScope {
        val port = ctx.port(EvenAiPort) ?: return@coroutineScope
        val settings = ctx.settings.map { EvenAiConfigs.parse(it) }.stateIn(this)
        val local = LocalTime(deps.utcOffset)
        val shared = EngineShared(settings, local, HistoryPager(deps.history, local))
        val e = EvenAiEngine(port, ctx, deps, shared, this)
        launch { e.run() }
        launch { ctx.phoneNotifications.collect { shared.received(it) } }
        launch { port.requests.collect { e.post(EvenAiEngine.Input.Request(it)) } }
        // The home push first: on the G2 it also tells which schema the glasses speak, which the config depends on.
        launch {
            if (e.sendHome() == PortResult.Unsupported) ctx.log("even_ai: no home screen on these glasses")
            combine(settings, port.abilities) { s, _ -> s.device }.collect { config ->
                val r = port.configure(config)
                if (r != PortResult.Ok) ctx.log("even_ai: config not applied: $r")
            }
        }
        engine = e
        try {
            ctx.events.filterIsInstance<AiTrigger>().collect { e.post(EvenAiEngine.Input.Trigger(it)) }
        } finally {
            engine = null
        }
    }

    /** Whether the feature runs on connected glasses, so [ask] shows the answer there. */
    val running: Boolean get() = engine != null

    /**
     * A typed question through the configured backend, shown on the glasses like a spoken one. Ends with one
     * [AskProgress.Done]; while the glasses are not connected that is all it sends.
     */
    fun ask(question: String): Flow<AskProgress> = channelFlow {
        val e = engine
        if (e == null) {
            send(AskProgress.Done("the glasses are not connected", onGlasses = false))
            return@channelFlow
        }
        val done = CompletableDeferred<Unit>()
        e.post(
            EvenAiEngine.Input.Typed(question) { p ->
                trySend(p)
                if (p is AskProgress.Done) done.complete(Unit)
            },
        )
        done.await()
    }

    companion object {
        val ID = FeatureId("even_ai")

        /** Ours: how long a yes/no card waits; the lapin server's own tool budget is 20 s (v1 LAPIN.md §2). */
        val CONFIRM_TIMEOUT: Duration = 20.seconds

        /** Phone notifications kept for the suggestions and the `recent_notifications` tool. */
        const val KEEP_NOTIFICATIONS = 20
    }
}
