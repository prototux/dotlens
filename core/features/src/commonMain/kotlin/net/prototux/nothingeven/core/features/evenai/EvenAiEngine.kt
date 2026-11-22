package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.EvenAiPort
import net.prototux.nothingeven.core.device.EvenAiRequest
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.features.evenai.history.HistoryPager
import net.prototux.nothingeven.core.features.evenai.suggest.HomeScreen
import net.prototux.nothingeven.core.features.evenai.suggest.SuggestionInputs
import net.prototux.nothingeven.core.features.evenai.suggest.SuggestionMaker
import net.prototux.nothingeven.core.features.evenai.tools.CardAnswer
import net.prototux.nothingeven.core.features.evenai.tools.CardAnswers
import net.prototux.nothingeven.core.providers.calendar.CalendarProvider
import kotlin.coroutines.cancellation.CancellationException

/** Engine state the turns share: settings, card answers, the pager and what the phone received. */
internal class EngineShared(
    val settings: StateFlow<EvenAiSettings>,
    val local: LocalTime,
    val pager: HistoryPager,
) {
    val cards = CardAnswers()
    private val notifications = MutableStateFlow<List<GlassesNotification>>(emptyList())

    fun recentNotifications(): List<GlassesNotification> = notifications.value

    fun received(n: GlassesNotification) = notifications.update { (it + n).takeLast(EvenAiFeature.KEEP_NOTIFICATIONS) }
}

/**
 * One connection's Even AI: an actor over the wearer's triggers, the glasses' requests and typed questions.
 * A session is the popup from ENTER to EXIT (one history topic); its turns run one at a time. After an answer
 * the popup closes when nothing happens for `auto_exit_s` (2.4.1 firmware may close it first itself).
 */
internal class EvenAiEngine(
    private val port: EvenAiPort,
    private val ctx: FeatureContext,
    private val deps: EvenAiDeps,
    private val shared: EngineShared,
    private val scope: CoroutineScope,
) {
    sealed interface Input {
        data class Trigger(val trigger: AiTrigger) : Input
        data class Request(val request: EvenAiRequest) : Input
        data class Typed(val question: String, val progress: (AskProgress) -> Unit) : Input
        data class TurnEnded(val seq: Int, val followUp: Boolean) : Input
        data class IdleOver(val seq: Int) : Input
    }

    private val inputs = Channel<Input>(Channel.UNLIMITED)
    private val runner = TurnRunner(port, ctx, deps, shared)
    private val suggestions = SuggestionMaker(
        SuggestionInputs(
            calendars = ctx.providers.all(CalendarProvider),
            tasks = deps.apps.tasks,
            notes = deps.apps.notes,
            notifications = shared::recentNotifications,
            history = deps.history,
        ),
        shared.local,
    )

    // Confined to the actor ([run]).
    private var session: Long? = null
    private var turn: Job? = null
    private var turnSeq = 0
    private var speechEnd: CompletableDeferred<Unit>? = null
    private var idle: Job? = null
    private var idleSeq = 0

    @kotlin.concurrent.Volatile
    private var home: HomeScreen? = null

    fun post(input: Input) {
        if (inputs.trySend(input).isFailure) input.dropped()
    }

    /** Until cancelled; typed questions still queued then get their Done. */
    suspend fun run() {
        try {
            for (input in inputs) handle(input)
        } finally {
            inputs.close()
            while (true) inputs.tryReceive().getOrNull()?.dropped() ?: break
        }
    }

    /** The home screen; also how the port learns the glasses' schema (see the G2 port). */
    suspend fun sendHome(): PortResult {
        val screen = suggestions.home(ctx.clock.now(), shared.settings.value.suggestions)
        home = screen
        return port.home(screen.greeting, screen.suggestions)
    }

    private suspend fun handle(input: Input) {
        when (input) {
            is Input.Trigger -> trigger(input.trigger)
            is Input.Request -> request(input.request)
            is Input.Typed -> if (turn != null) {
                input.progress(AskProgress.Done("Even AI is busy with another question", onGlasses = false))
            } else {
                start(TurnInput.Typed(input.question, input.progress))
            }
            is Input.TurnEnded -> if (input.seq == turnSeq) {
                turn = null
                speechEnd = null
                if (input.followUp && session != null) start(TurnInput.Voice(AiTrigger(AiTrigger.Kind.WakeUp))) else armIdle()
            }
            is Input.IdleOver -> if (input.seq == idleSeq && turn == null && session != null) {
                session = null
                port.exit()
            }
        }
    }

    private suspend fun trigger(t: AiTrigger) {
        when (t.kind) {
            // 2.4.1 long-press release (EvenAILongPressInfo): a long hold is push-to-talk, its release ends speech.
            // Reading "long" as push-to-talk is ours; unverified on hardware.
            AiTrigger.Kind.LongLongPress -> speechEnd?.complete(Unit)
            AiTrigger.Kind.ShortLongPress, AiTrigger.Kind.Suggestion -> {}
            AiTrigger.Kind.WakeUp, AiTrigger.Kind.LongPress, AiTrigger.Kind.Menu ->
                if (turn != null) ctx.log("even_ai: wake-up while answering, ignored") else start(TurnInput.Voice(t))
        }
    }

    private suspend fun request(r: EvenAiRequest) {
        when (r) {
            EvenAiRequest.Closed -> closed()
            is EvenAiRequest.SpeechEnded -> speechEnd?.complete(Unit)
            EvenAiRequest.Activity -> if (idle != null) armIdle()
            EvenAiRequest.HomeRequested -> scope.launch { sendHome() }
            is EvenAiRequest.SuggestionConfirm -> {
                val text = home?.suggestions?.firstOrNull { it.id == r.suggestionId }?.text
                when {
                    text == null -> ctx.log("even_ai: unknown suggestion ${r.suggestionId}")
                    turn != null -> ctx.log("even_ai: suggestion picked while answering, ignored")
                    else -> start(TurnInput.Typed(text))
                }
            }
            is EvenAiRequest.SkillConfirm -> resolve(r.instance, CardAnswer.Confirmed(r.selected))
            is EvenAiRequest.SkillCancel -> resolve(r.instance, CardAnswer.Cancelled)
            is EvenAiRequest.SkillTimeout -> resolve(r.instance, CardAnswer.TimedOut)
            is EvenAiRequest.History -> scope.launch { port.history(r.query, shared.pager.page(r.query)) }
            is EvenAiRequest.DeleteRecord -> scope.launch { guarded { deps.history.deleteTurn(HistoryPager.turnOf(r.id)) } }
            is EvenAiRequest.DeleteTopic -> scope.launch { guarded { deps.history.deleteSession(r.id) } }
        }
    }

    private suspend fun start(input: TurnInput) {
        idle?.cancel()
        idle = null
        // Every wake-up is answered with ENTER (the firmware waits ~3 s for it); a typed turn reuses an open popup.
        val current = session
        val id = (if (current != null && input !is TurnInput.Voice) current else open())
            ?: return input.failed("the glasses did not open Even AI")
        val end = CompletableDeferred<Unit>()
        val seq = ++turnSeq
        speechEnd = end
        turn = scope.launch {
            var followUp = false
            var reported = false
            try {
                followUp = runner.run(id, input, end)
                reported = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ctx.log("even_ai: turn failed: $e")
                input.failed("Even AI failed: ${e.message}")
                reported = true
            } finally {
                if (!reported) input.failed("the turn was cancelled")
                post(Input.TurnEnded(seq, followUp))
            }
        }
    }

    /**
     * ENTER must answer the wake-up within ~3 s (`PROTOCOL_NATIVE.md` §1.4 step 2), so it goes before anything else.
     * An open session (one history topic) carries on.
     */
    private suspend fun open(): Long? {
        val r = port.open()
        if (r != PortResult.Ok) {
            ctx.log("even_ai: popup not opened: $r")
            return null
        }
        return session ?: deps.history.newSession(ctx.clock.now()).also { session = it }
    }

    private fun closed() {
        turn?.cancel()
        turn = null
        speechEnd = null
        idle?.cancel()
        idle = null
        session = null
        deps.audioOut?.stop()
    }

    private fun armIdle() {
        idle?.cancel()
        if (session == null) return
        val seq = ++idleSeq
        val wait = shared.settings.value.autoExit
        idle = scope.launch {
            delay(wait)
            post(Input.IdleOver(seq))
        }
    }

    private suspend fun resolve(instance: Int, answer: CardAnswer) {
        if (!shared.cards.resolve(instance, answer)) ctx.log("even_ai: answer for card $instance, which nobody waits for")
    }

    private suspend fun guarded(block: suspend () -> Unit) = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ctx.log("even_ai: history change failed: $e")
    }

    private fun Input.dropped() {
        if (this is Input.Typed) progress(AskProgress.Done("the glasses disconnected", onGlasses = false))
    }

    private fun TurnInput.failed(why: String) {
        if (this is TurnInput.Typed) progress(AskProgress.Done(why, onGlasses = false))
    }
}
