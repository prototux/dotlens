package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.features.evenai.AssistantServices
import net.prototux.nothingeven.core.features.evenai.backend.AssistantBackend
import net.prototux.nothingeven.core.features.evenai.backend.AssistantEvent
import net.prototux.nothingeven.core.features.evenai.backend.AssistantFailure
import net.prototux.nothingeven.core.features.evenai.backend.LinkedAssistant
import net.prototux.nothingeven.core.features.evenai.backend.forTurns
import net.prototux.nothingeven.core.features.evenai.tools.DeviceTools
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.assistant.AssistantStatus
import net.prototux.nothingeven.core.providers.llm.LlmProvider
import net.prototux.nothingeven.core.providers.search.SearchProvider
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.tts.TtsProvider
import net.prototux.nothingeven.core.providers.assistant.AssistantBackend as LinkBackend
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.ProviderRef

/**
 * Even AI's providers as config.toml and the SecretStore pick them (D25): built for every turn, so an edit on
 * the Providers screen applies to the next question. [lapin] is the lapin backend for `EvenAiDeps.backends`;
 * its link is rebuilt when the `[lapin]` settings change.
 */
class AssistantProviders(
    private val config: StateFlow<AppConfig>,
    private val builder: ProviderBuilder,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
) {
    private val feature = Feature.EvenAi.id

    /** What a turn uses now; a kind that is not configured is null and the turn says so. */
    suspend fun services(): AssistantServices {
        val c = config.value
        return AssistantServices(
            stt = build(c, "stt", "openai") as? SttProvider,
            llm = (build(c, "llm", "openai") as? LlmProvider)?.forTurns(),
            tts = build(c, "tts", "openai") as? TtsProvider,
            search = search(c),
        )
    }

    /** Which of the pipeline's kinds would build now, for the Even AI screen. */
    suspend fun pipelineProblems(): List<String> {
        val c = config.value
        return listOf("llm", "stt").mapNotNull { kind ->
            val ref = ref(c, kind, "openai")
            (builder.build(ref, values(c, ref), feature, c.evenCloud()) as? ProviderBuild.Missing)?.why
        }
    }

    private suspend fun build(c: AppConfig, kind: String, default: String): Provider? {
        val ref = ref(c, kind, default)
        val values = values(c, ref)
        // Nothing typed at all: not configured, which is not worth a log line per turn.
        if (values.isEmpty()) return null
        return when (val b = builder.build(ref, values, feature, c.evenCloud())) {
            is ProviderBuild.Ok -> b.provider
            is ProviderBuild.Missing -> null.also { log("even_ai: ${b.why}") }
        }
    }

    /** The Even AI "search engine" URL wins over the Providers screen's search server. */
    private suspend fun search(c: AppConfig): SearchProvider? {
        val ref = ref(c, "search", "searxng")
        val values = values(c, ref).let { v -> c.evenAi.searchEngineUrl.takeIf { it.isNotBlank() }?.let { v + ("url" to SettingValue.Text(it)) } ?: v }
        if (values["url"] == null) return null
        return (builder.build(ref, values, feature, c.evenCloud()) as? ProviderBuild.Ok)?.provider as? SearchProvider
    }

    private fun ref(c: AppConfig, kind: String, default: String) = ProviderRef(kind, c.providerSettings().selected[kind] ?: default)

    private fun values(c: AppConfig, ref: ProviderRef): Map<String, SettingValue> = c.providerSettings().values(ref)

    private fun AppConfig.evenCloud(): Boolean = feature in netSettings().evenCloudFeatures

    private val lapinLock = Mutex()
    private var lapinKey: Map<String, SettingValue>? = null
    private var lapinLink: LinkedAssistant? = null
    private var statusJob: Job? = null
    private val lapinState = MutableStateFlow<AssistantStatus>(AssistantStatus.Offline("not configured"))

    /** The lapin link's state; Offline("not configured") without a server URL. */
    val lapinStatus: StateFlow<AssistantStatus> = lapinState.asStateFlow()

    /** Lapin for the Even AI feature: each turn uses the link for the current `[lapin]` settings. */
    val lapin: AssistantBackend = object : AssistantBackend {
        override fun session(trigger: AiTrigger, mic: Flow<Pcm16k>, tools: DeviceTools): Flow<AssistantEvent> =
            flow { emitAll(currentLapin()?.session(trigger, mic, tools) ?: unconfigured()) }

        override fun ask(question: String, tools: DeviceTools): Flow<AssistantEvent> =
            flow { emitAll(currentLapin()?.ask(question, tools) ?: unconfigured()) }
    }

    private fun unconfigured() = flowOf(AssistantEvent.Failed(AssistantFailure.Unreachable, "no lapin server is set"))

    private suspend fun currentLapin(): LinkedAssistant? = lapinLock.withLock {
        val c = config.value
        val ref = ProviderRef("assistant", "lapin")
        val values = values(c, ref)
        if (values == lapinKey) return@withLock lapinLink
        lapinLink?.close()
        lapinKey = values
        lapinLink = when (val b = if (c.lapin.url.isBlank()) null else builder.build(ref, values, feature, c.evenCloud())) {
            null -> null
            is ProviderBuild.Ok -> (b.provider as? LinkBackend)?.let { LinkedAssistant(it, scope) }
            is ProviderBuild.Missing -> null.also { log("even_ai: ${b.why}") }
        }
        statusJob?.cancel()
        lapinState.value = AssistantStatus.Offline("not configured")
        statusJob = lapinLink?.let { link -> scope.launch { link.status.collect { lapinState.value = it } } }
        lapinLink
    }
}
