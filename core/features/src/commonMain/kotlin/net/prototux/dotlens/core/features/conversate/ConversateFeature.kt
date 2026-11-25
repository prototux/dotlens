package net.prototux.nothingeven.core.features.conversate

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.conversate.ConversatePort
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.Providers
import net.prototux.nothingeven.core.providers.conversate.DiarisationProvider
import net.prototux.nothingeven.core.providers.decision.DecisionModel
import net.prototux.nothingeven.core.providers.llm.LlmProvider
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import net.prototux.nothingeven.core.providers.stt.SttProvider
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Instant

/** The user's servers for one session, picked from the configured providers. */
class ConversateServices(
    val stt: SttProvider? = null,
    val llm: LlmProvider? = null,
    /** Every configured decision model; the session takes the one `decision_model` names. */
    val decision: List<DecisionModel> = emptyList(),
    val diarisation: DiarisationProvider? = null,
)

/** Everything Conversate uses besides the glasses: the app graph builds it. */
class ConversateDeps(
    val services: suspend (Providers) -> ConversateServices = { p ->
        ConversateServices(p.first(SttProvider), p.first(LlmProvider), p.all(DecisionModel), p.first(DiarisationProvider))
    },
    /** The phone or desktop microphone, used when the glasses send none. */
    val phoneMic: AudioIn? = null,
    /** Null keeps nothing (`DbSessionStore` in the apps). */
    val store: SessionStore? = null,
    /** Null: no prep notes on the glasses and no knowledge-base passages (`DbKnowledge` in the apps). */
    val knowledge: KnowledgeSource? = null,
    /** Null: action items stay in the insights. */
    val quickList: QuickListSink? = null,
    /** The platform's UTC offset at an instant (session titles). */
    val utcOffset: (Instant) -> Duration = { Duration.ZERO },
)

/**
 * Conversate (PLAN §4b, §5 P5): the glasses' meeting copilot fed by the user's own servers. Opened from the glasses
 * (prep-note picker, then a session) or the app; captions from the glasses' microphone through speech to text,
 * cue cards when the decision engine (rules, or Laya/Jev with a fallback to the rules) and the user's LLM find
 * something worth an interruption, dwell feedback from the glasses, mid-session summaries, and after the session a
 * summary, insights (topics, questions, action items to the QuickList, talk ratio with diarisation), the session
 * in the database and the knowledge base.
 */
class ConversateFeature(private val deps: ConversateDeps = ConversateDeps()) : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(ConversatePort)
    override val settings: SettingsSchema = ConversateConfigs.schema

    private val stateFlow = MutableStateFlow(ConversateState())

    /** What the app's Conversate screen shows. */
    val state: StateFlow<ConversateState> = stateFlow.asStateFlow()

    @Volatile
    private var host: ConversateHost? = null

    override suspend fun run(ctx: FeatureContext): Unit = coroutineScope {
        val port = ctx.port(ConversatePort) ?: return@coroutineScope
        val settings = ctx.settings.map { ConversateConfigs.parse(it) }.stateIn(this)
        val h = ConversateHost(port, ctx, settings, deps, stateFlow, this)
        host = h
        try {
            launch { port.requests.collect { h.post(ConversateHost.Input.Request(it)) } }
            h.run()
        } finally {
            host = null
            // The link dropped or the feature stopped: keep what was said.
            withContext(NonCancellable) { h.lost() }
        }
    }

    /** Starts a session from the phone with prep note [noteDocId] (a knowledge-base document); false without glasses. */
    fun start(noteDocId: Long? = null): Boolean = host?.post(ConversateHost.Input.Start(noteDocId)) ?: false

    /** Ends the running session from the phone; false without glasses. */
    fun stop(): Boolean = host?.post(ConversateHost.Input.Stop) ?: false

    companion object {
        val ID = FeatureId("conversate")
    }
}
