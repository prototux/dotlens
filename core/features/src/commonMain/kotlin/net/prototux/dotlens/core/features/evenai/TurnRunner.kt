package net.prototux.dotlens.core.features.evenai

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import net.prototux.dotlens.core.device.AiPrompt
import net.prototux.dotlens.core.device.AiTrigger
import net.prototux.dotlens.core.device.EvenAiPort
import net.prototux.dotlens.core.device.NotificationPort
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.SettingsPort
import net.prototux.dotlens.core.device.TurnId
import net.prototux.dotlens.core.device.TurnRef
import net.prototux.dotlens.core.device.audio.AudioException
import net.prototux.dotlens.core.device.audio.AudioIn
import net.prototux.dotlens.core.device.audio.FallbackAudioIn
import net.prototux.dotlens.core.device.audio.MicPort
import net.prototux.dotlens.core.device.audio.AudioOut
import net.prototux.dotlens.core.device.audio.Pcm16k
import net.prototux.dotlens.core.device.audio.PcmChunk
import net.prototux.dotlens.core.features.FeatureContext
import net.prototux.dotlens.core.features.evenai.backend.AssistantBackend
import net.prototux.dotlens.core.features.evenai.backend.AssistantEvent
import net.prototux.dotlens.core.features.evenai.backend.AssistantFailure
import net.prototux.dotlens.core.features.evenai.backend.ChatMessage
import net.prototux.dotlens.core.features.evenai.backend.PipelineBackend
import net.prototux.dotlens.core.features.evenai.backend.PipelineConfig
import net.prototux.dotlens.core.features.evenai.backend.PipelineServices
import net.prototux.dotlens.core.features.evenai.history.AiTurnRecord
import net.prototux.dotlens.core.features.evenai.history.HistoryPager
import net.prototux.dotlens.core.features.evenai.suggest.SuggestionKind
import net.prototux.dotlens.core.features.evenai.tools.CardHost
import net.prototux.dotlens.core.features.evenai.tools.Confirmation
import net.prototux.dotlens.core.features.evenai.tools.DeviceTools
import net.prototux.dotlens.core.features.evenai.tools.GlassesTools
import net.prototux.dotlens.core.features.evenai.tools.ToolArgs
import net.prototux.dotlens.core.features.evenai.tools.ToolContext
import net.prototux.dotlens.core.features.evenai.tools.ToolResult
import net.prototux.dotlens.core.providers.calendar.CalendarProvider
import net.prototux.dotlens.core.providers.tts.audio
import kotlin.coroutines.cancellation.CancellationException

/** What starts a turn: the wearer's voice, or a typed question (a confirmed suggestion, the phone's test box). */
internal sealed interface TurnInput {
    data class Voice(val trigger: AiTrigger) : TurnInput
    data class Typed(val question: String, val progress: (AskProgress) -> Unit = {}) : TurnInput
}

/**
 * One turn on the glasses: runs the backend, shows its question and streamed answer, its cards and device actions,
 * speaks the answer when asked to, and saves the turn. A failure never leaves the popup on a spinner (v1): it gets
 * the device's error prompt and a line of text. Returns whether the backend wants to listen again.
 */
internal class TurnRunner(
    private val port: EvenAiPort,
    private val ctx: FeatureContext,
    private val deps: EvenAiDeps,
    private val engine: EngineShared,
) {
    private class Outcome(
        val question: String,
        val answer: String,
        val failure: AssistantEvent.Failed?,
        val followUp: Boolean,
        val voiced: Boolean,
        val asked: Boolean,
    )

    suspend fun run(session: Long, input: TurnInput, speechEnd: Deferred<Unit>): Boolean {
        val s = engine.settings.value
        val history = deps.history
        val turnId = history.newTurn(session, ctx.clock.now())
        val ask = TurnRef(TurnId(turnId), HistoryPager.questionId(turnId))
        val answer = TurnRef(TurnId(turnId), HistoryPager.answerId(turnId))
        val progress: (AskProgress) -> Unit = (input as? TurnInput.Typed)?.progress ?: {}
        val services = deps.services(ctx.providers)
        val cards = CardHost(port, answer, engine.cards, EvenAiFeature.CONFIRM_TIMEOUT) { progress(AskProgress.Step(it)) }
        val tools = observed(tools(services, cards, s), progress)
        val pipeline = pipeline(session, turnId, services, s)
        val chosen = backendFor(s.backend) ?: pipeline
        val turn = Turn(ask, answer, tools, cards, progress, speechEnd, s)
        var outcome = turn.play(chosen, input)
        val unreachable = outcome.failure?.failure == AssistantFailure.Unreachable
        if (unreachable && !outcome.asked && chosen !== pipeline && s.fallback == Fallback.Pipeline) {
            ctx.log("even_ai: ${s.backend} unreachable (${outcome.failure?.detail}), answering with the pipeline")
            outcome = turn.play(pipeline, input)
        }
        finish(turn, outcome)
        // Before the answer is read aloud: closing the popup meanwhile cancels the turn, not its place in the history.
        save(session, turnId, outcome)
        speakAnswer(turn, outcome, services)
        progress(AskProgress.Done(outcome.failure?.let { failureMessage(it) }, onGlasses = true))
        return outcome.followUp && outcome.failure == null
    }

    private inner class Turn(
        val ask: TurnRef,
        val answer: TurnRef,
        val tools: DeviceTools,
        val cards: CardHost,
        val progress: (AskProgress) -> Unit,
        val speechEnd: Deferred<Unit>,
        val s: EvenAiSettings,
    ) {
        suspend fun play(backend: AssistantBackend, input: TurnInput): Outcome = coroutineScope {
            var question = ""
            val text = StringBuilder()
            var failure: AssistantEvent.Failed? = null
            var followUp = false
            var voiced = false
            var asked = false
            val events = when (input) {
                is TurnInput.Typed -> backend.ask(input.question, tools)
                is TurnInput.Voice -> microphone()?.let { backend.session(input.trigger, it.capture().until(speechEnd), tools) }
            }
            if (events == null) failure = AssistantEvent.Failed(AssistantFailure.Audio, "no microphone")
            events?.failingAsAudio()?.collect { e ->
                when (e) {
                    is AssistantEvent.Question -> {
                        question = e.text
                        if (port.ask(ask, e.text) == PortResult.Ok) asked = true
                    }
                    AssistantEvent.Thinking -> port.thinking()
                    is AssistantEvent.Answer -> {
                        text.append(e.chunk)
                        port.reply(answer, e.chunk, final = false)
                        progress(AskProgress.Reply(e.chunk))
                    }
                    // A backend only sends its own voice when asked to ([lapin] play_replies), so it always plays;
                    // speak_replies is our TTS for answers that came without one (P4 review: the two flags clashed).
                    is AssistantEvent.Voice -> {
                        voiced = true
                        deps.audioOut?.let { out -> launch { speak(out) { e.pcm } } }
                    }
                    is AssistantEvent.Confirm -> confirm(e)
                    is AssistantEvent.Failed -> failure = e
                    is AssistantEvent.Done -> followUp = e.followUp
                }
            }
            Outcome(question, text.toString(), failure, followUp, voiced, asked)
        }

        /** A microphone that fails (permission, busy) ends the turn like any other failure, with an answer on the glasses. */
        private fun Flow<AssistantEvent>.failingAsAudio(): Flow<AssistantEvent> = catch { e ->
            if (e !is AudioException) throw e
            emit(AssistantEvent.Failed(AssistantFailure.Audio, e.message ?: "microphone failed"))
        }

        /** Without cards (2.3.2) the question goes out as text and the backend hears the answer or times out (v1). */
        private suspend fun confirm(e: AssistantEvent.Confirm) {
            when (cards.confirm(e.summary)) {
                Confirmation.Yes -> e.answer.complete(true)
                Confirmation.No -> e.answer.complete(false)
                // Silence is not a "no": the backend's own timeout answers it (P4 review).
                Confirmation.NoAnswer -> ctx.log("even_ai: a confirmation got no answer")
                null -> port.reply(answer, "${e.summary}?", final = true)
            }
        }
    }

    private suspend fun finish(turn: Turn, o: Outcome) {
        val failure = o.failure
        if (failure == null) {
            port.reply(turn.answer, "", final = true)
            return
        }
        ctx.log("even_ai: turn failed, ${failure.failure}: ${failure.detail}")
        port.prompt(turn.answer, promptFor(failure.failure))
        if (failure.failure != AssistantFailure.NothingHeard) port.reply(turn.answer, failureMessage(failure), final = true)
    }

    private suspend fun speakAnswer(turn: Turn, o: Outcome, services: AssistantServices) {
        val out = deps.audioOut ?: return
        val tts = services.tts ?: return
        if (o.failure != null || o.voiced || o.answer.isBlank() || !turn.s.speakReplies) return
        speak(out) { tts.speak(o.answer).audio { ctx.log("even_ai: text to speech failed: ${it.message}") } }
    }

    private suspend fun save(session: Long, turnId: Long, o: Outcome) {
        val history = deps.history
        if (o.question.isBlank()) {
            history.deleteTurn(turnId)
            return
        }
        val failed = o.failure?.let { promptFor(it.failure) }
        history.saveTurn(AiTurnRecord(turnId, session, ctx.clock.now(), o.question, o.answer, failed))
        if (port.abilities.value.history) engine.pager.topic(session)?.let { port.topic(it) }
    }

    private suspend fun speak(out: AudioOut, pcm: () -> Flow<PcmChunk>) {
        try {
            out.play(pcm())
        } catch (e: CancellationException) {
            out.stop()
            throw e
        } catch (e: Exception) {
            ctx.log("even_ai: speaking the answer failed: $e")
        }
    }

    /**
     * The glasses' microphone (native Even AI streams without being armed), else the phone's or desktop's
     * ([EvenAiDeps.audioIn]); with both, the phone takes over when the glasses send nothing (v1).
     */
    private fun microphone(): AudioIn? {
        val glasses = ctx.port(MicPort)?.native
        val phone = deps.audioIn
        if (glasses == null || phone == null) return glasses ?: phone
        return FallbackAudioIn(glasses, phone) { ctx.log("even_ai: $it; using the ${phone.name} microphone") }
    }

    private fun backendFor(choice: BackendChoice): AssistantBackend? = when (choice) {
        BackendChoice.Pipeline -> null
        BackendChoice.Lapin, BackendChoice.Offline -> deps.backends[choice].also {
            if (it == null) ctx.log("even_ai: no $choice backend in this build, using the pipeline")
        }
    }

    private fun pipeline(session: Long, turnId: Long, services: AssistantServices, s: EvenAiSettings) = PipelineBackend(
        services = { PipelineServices(services.stt, services.llm) },
        config = { PipelineConfig(systemPrompt = s.systemPrompt, intents = s.voiceIntents) },
        context = { earlier(session, turnId, s.historyTurns) },
        localTime = { engine.local.stamp(ctx.clock.now()) },
    )

    /** The session's earlier turns for the model (v1 `history_turns`). */
    private suspend fun earlier(session: Long, turnId: Long, turns: Int): List<ChatMessage> =
        deps.history.turns(session).filter { it.id != turnId && it.failed == null }.takeLast(turns)
            .flatMap { listOf(ChatMessage.User(it.question), ChatMessage.Assistant(it.answer)) }

    private suspend fun tools(services: AssistantServices, cards: CardHost, s: EvenAiSettings) = GlassesTools(
        ToolContext(
            settings = ctx.port(SettingsPort),
            notifications = ctx.port(NotificationPort),
            status = { ctx.status.value },
            apps = deps.apps,
            cards = cards,
            calendars = ctx.providers.all(CalendarProvider),
            search = services.search,
            // The same switch that keeps notification texts off the home screen keeps them from the model.
            recentNotifications = if (SuggestionKind.Notifications in s.suggestions) engine::recentNotifications else null,
            clock = ctx.clock,
            local = engine.local,
        ),
    )

    /** Tool calls become steps of a typed question, for the phone's test box. */
    private fun observed(inner: DeviceTools, progress: (AskProgress) -> Unit): DeviceTools = object : DeviceTools {
        override val specs = inner.specs

        override suspend fun call(name: String, args: ToolArgs): ToolResult =
            inner.call(name, args).also { progress(AskProgress.Step("$name: ${it.text}")) }
    }

    companion object {
        const val SERVER_DOWN = "The assistant server is not reachable."
        const val SPEECH_DOWN = "The speech server is not reachable."
        const val NO_MICROPHONE = "No microphone is available."

        fun promptFor(f: AssistantFailure): AiPrompt = when (f) {
            AssistantFailure.Unreachable -> AiPrompt.ServerError
            AssistantFailure.NothingHeard -> AiPrompt.NotUnderstood
            AssistantFailure.SpeechServer -> AiPrompt.SpeechServerError
            AssistantFailure.AiServer -> AiPrompt.AiServerError
            AssistantFailure.Audio -> AiPrompt.AudioError
        }

        fun failureMessage(f: AssistantEvent.Failed): String = when (f.failure) {
            AssistantFailure.Unreachable, AssistantFailure.AiServer -> SERVER_DOWN
            AssistantFailure.SpeechServer -> SPEECH_DOWN
            AssistantFailure.Audio -> NO_MICROPHONE
            AssistantFailure.NothingHeard -> "Nothing was heard."
        }
    }
}

/** The microphone until [signal] (the glasses' VAD, a push-to-talk release) or its own end. */
internal fun Flow<Pcm16k>.until(signal: Deferred<Unit>): Flow<Pcm16k> = channelFlow {
    val reader = launch { collect { send(it) } }
    select {
        reader.onJoin {}
        signal.onAwait {}
    }
    reader.cancel()
}
