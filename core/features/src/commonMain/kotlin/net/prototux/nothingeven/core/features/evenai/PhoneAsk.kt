package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import net.prototux.nothingeven.core.features.evenai.backend.AssistantBackend
import net.prototux.nothingeven.core.features.evenai.backend.AssistantEvent
import net.prototux.nothingeven.core.features.evenai.backend.AssistantFailure
import net.prototux.nothingeven.core.features.evenai.backend.PipelineBackend
import net.prototux.nothingeven.core.features.evenai.backend.PipelineConfig
import net.prototux.nothingeven.core.features.evenai.backend.PipelineServices
import net.prototux.nothingeven.core.features.evenai.history.AiTurnRecord
import net.prototux.nothingeven.core.features.evenai.tools.DeviceTools
import net.prototux.nothingeven.core.providers.Providers
import kotlin.time.Clock

/**
 * A typed question answered without the glasses (the phone's test box while they are off, `ne ask`): the same
 * backends and history as a spoken turn, but no device tools and nothing shown on the glasses. With the glasses
 * connected, [EvenAiFeature.ask] is the one to use.
 */
class PhoneAsk(
    private val deps: EvenAiDeps,
    private val providers: Providers,
    private val clock: Clock = Clock.System,
    private val log: (String) -> Unit = {},
) {
    fun ask(question: String, s: EvenAiSettings): Flow<AskProgress> = flow {
        val services = deps.services(providers)
        val local = LocalTime(deps.utcOffset)
        val pipeline = PipelineBackend(
            services = { PipelineServices(services.stt, services.llm) },
            config = { PipelineConfig(systemPrompt = s.systemPrompt, intents = false) },
            localTime = { local.stamp(clock.now()) },
        )
        val chosen = deps.backends[s.backend].takeIf { s.backend != BackendChoice.Pipeline } ?: pipeline
        var outcome = play(chosen, question)
        if (outcome.failure?.failure == AssistantFailure.Unreachable && chosen !== pipeline && s.fallback == Fallback.Pipeline) {
            log("even_ai: ${s.backend} unreachable (${outcome.failure?.detail}), answering with the pipeline")
            emit(AskProgress.Step("${s.backend} is unreachable; answering with your servers"))
            outcome = play(pipeline, question)
        }
        save(question, outcome)
        emit(AskProgress.Done(outcome.failure?.let { "${TurnRunner.failureMessage(it)} (${it.detail})" }, onGlasses = false))
    }

    private class Outcome(val answer: String, val failure: AssistantEvent.Failed?)

    private suspend fun FlowCollector<AskProgress>.play(backend: AssistantBackend, question: String): Outcome {
        val text = StringBuilder()
        var failure: AssistantEvent.Failed? = null
        backend.ask(question, DeviceTools.NONE).collect { e ->
            when (e) {
                is AssistantEvent.Answer -> {
                    text.append(e.chunk)
                    emit(AskProgress.Reply(e.chunk))
                }
                is AssistantEvent.Failed -> failure = e
                // Nothing on the phone can answer a yes/no card: the backend times it out.
                is AssistantEvent.Confirm -> emit(AskProgress.Step("needs a yes or no on the glasses: ${e.summary}"))
                AssistantEvent.Thinking, is AssistantEvent.Question, is AssistantEvent.Voice, is AssistantEvent.Done -> Unit
            }
        }
        return Outcome(text.toString(), failure)
    }

    private suspend fun save(question: String, o: Outcome) {
        val now = clock.now()
        val h = deps.history
        val session = h.newSession(now)
        val turn = h.newTurn(session, now)
        h.saveTurn(AiTurnRecord(turn, session, now, question, o.answer, o.failure?.let { TurnRunner.promptFor(it.failure) }))
    }
}
