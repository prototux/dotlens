package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.features.evenai.AskProgress
import net.prototux.nothingeven.core.features.evenai.EvenAiConfigs
import net.prototux.nothingeven.core.features.evenai.EvenAiDeps
import net.prototux.nothingeven.core.features.evenai.EvenAiFeature
import net.prototux.nothingeven.core.features.evenai.EvenAiSettings
import net.prototux.nothingeven.core.features.evenai.PhoneAsk
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.assistant.AssistantStatus
import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.ui.graph.AiHistory
import net.prototux.nothingeven.ui.graph.AskEvent
import net.prototux.nothingeven.ui.graph.Assistant
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Readiness
import net.prototux.nothingeven.ui.model.AssistantBackendId

/**
 * Even AI for the screens. A typed question goes through the glasses' Even AI feature when it runs (shown on
 * the glasses), else through [PhoneAsk] with the same backends and history.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveAssistant(
    private val config: StateFlow<AppConfig>,
    private val providers: AssistantProviders,
    private val deps: EvenAiDeps,
    override val history: AiHistory,
    private val feature: () -> EvenAiFeature?,
    scope: CoroutineScope,
    private val log: (String) -> Unit = {},
) : Assistant {
    override val backends: Set<AssistantBackendId> = setOf(AssistantBackendId.Pipeline, AssistantBackendId.Lapin)

    override val readiness: StateFlow<Map<AssistantBackendId, Readiness>> =
        combine(config, providers.lapinStatus) { c, lapin -> c to lapin }
            .mapLatest { (c, lapin) -> mapOf(AssistantBackendId.Pipeline to pipeline(c), AssistantBackendId.Lapin to lapin(c, lapin)) }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    override fun ask(question: String): Flow<AskEvent> = flow {
        val f = feature()?.takeIf { it.running }
        val progress = f?.ask(question) ?: PhoneAsk(deps, ProviderSet.Empty, log = log).ask(question, evenAiFeatureSettings(config.value))
        emitAll(progress.map(::event))
    }

    private suspend fun pipeline(c: AppConfig): Readiness {
        val problems = providers.pipelineProblems()
        if (problems.isNotEmpty()) return Readiness(false, problems.joinToString("; "))
        return Readiness(true, "${c.llm.model.ifBlank { "LLM" }} at ${c.llm.baseUrl}, speech at ${c.stt.baseUrl}")
    }

    private fun lapin(c: AppConfig, s: AssistantStatus): Readiness = when {
        c.lapin.url.isBlank() -> Readiness(false, "No lapin server URL on the Providers screen")
        s is AssistantStatus.Online -> Readiness(true, "Connected to ${s.server}")
        s is AssistantStatus.Pending -> Readiness(false, s.message)
        s is AssistantStatus.Refused -> Readiness(false, "Refused: ${s.message}")
        s is AssistantStatus.Offline && s.reason != null && s.reason != NOT_CONFIGURED -> Readiness(false, "Offline: ${s.reason}")
        else -> Readiness(true, "${c.lapin.url}; connects on the first question")
    }

    private fun event(p: AskProgress): AskEvent = when (p) {
        is AskProgress.Reply -> AskEvent.Reply(p.chunk)
        is AskProgress.Step -> AskEvent.Step(p.text)
        is AskProgress.Done -> AskEvent.Done(
            p.error?.let(Outcome::Failed) ?: Outcome.Ok(if (p.onGlasses) "on the glasses" else "here only: glasses off"),
        )
    }

    private companion object {
        const val NOT_CONFIGURED = "not configured"
    }
}

/** The Even AI feature's settings as config.toml sets them (the same values the feature itself reads). */
fun evenAiFeatureSettings(c: AppConfig): EvenAiSettings = when (val r = EvenAiConfigs.schema.resolve(featureValues(c, EvenAiFeature.ID))) {
    is SchemaResult.Valid -> EvenAiConfigs.parse(r.values)
    is SchemaResult.Invalid -> EvenAiSettings()
}
