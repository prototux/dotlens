package net.prototux.nothingeven.core.features.evenai.tools

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.CardOption
import net.prototux.nothingeven.core.device.EvenAiPort
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SkillCard
import net.prototux.nothingeven.core.device.TurnRef
import kotlin.time.Duration

sealed interface CardAnswer {
    data class Confirmed(val selected: List<Int>) : CardAnswer
    data object Cancelled : CardAnswer
    data object TimedOut : CardAnswer
}

/** Cards waiting for the wearer, by instance id; the glasses' confirm, cancel and timeout events resolve them. */
class CardAnswers {
    private val lock = Mutex()
    private val waiting = mutableMapOf<Int, CompletableDeferred<CardAnswer>>()
    private var counter = 0

    suspend fun nextInstance(): Int = lock.withLock { counter = counter % Int.MAX_VALUE + 1; counter }

    /** Registers before the card is shown, so an answer that comes back at once is not lost. */
    suspend fun register(instance: Int): CompletableDeferred<CardAnswer> =
        lock.withLock { waiting.getOrPut(instance) { CompletableDeferred() } }

    suspend fun release(instance: Int) {
        lock.withLock { waiting.remove(instance) }
    }

    /** False when nobody waits for [instance] (an old card, or a card that needs no answer). */
    suspend fun resolve(instance: Int, answer: CardAnswer): Boolean =
        lock.withLock { waiting[instance] }?.complete(answer) ?: false
}

enum class Confirmation { Yes, No, NoAnswer }

/** The skill cards of one turn, on the answer's [ref]. */
class CardHost(
    private val port: EvenAiPort,
    private val ref: TurnRef,
    private val answers: CardAnswers,
    private val confirmTimeout: Duration,
    private val onShown: (String) -> Unit = {},
) {
    /** False when the device cannot draw the card; the caller then says it in words. */
    suspend fun show(build: (instance: Int) -> SkillCard): Boolean {
        val card = build(answers.nextInstance())
        val r = port.skill(ref, card)
        if (r == PortResult.Ok) onShown("card: ${describe(card)}")
        return r == PortResult.Ok
    }

    /**
     * A yes/no card and the wearer's pick; null when the device has no cards. No answer within [confirmTimeout]
     * (ours; the glasses may time the card out first) is [Confirmation.NoAnswer], not a no: the backend that
     * asked keeps its own timeout (lapin answers silence itself). The wearer closing the card is a no.
     */
    suspend fun confirm(question: String): Confirmation? {
        val instance = answers.nextInstance()
        val card = SkillCard.Choice(instance, question, "", listOf(CardOption(YES, "Yes"), CardOption(NO, "No")))
        val ticket = answers.register(instance)
        try {
            if (port.skill(ref, card) != PortResult.Ok) return null
            onShown("card: $question (yes/no)")
            return when (val answer = withTimeoutOrNull(confirmTimeout) { ticket.await() } ?: CardAnswer.TimedOut) {
                is CardAnswer.Confirmed -> if (YES in answer.selected) Confirmation.Yes else Confirmation.No
                CardAnswer.Cancelled -> Confirmation.No
                CardAnswer.TimedOut -> Confirmation.NoAnswer
            }
        } finally {
            answers.release(instance)
        }
    }

    private fun describe(card: SkillCard): String = when (card) {
        is SkillCard.Choice -> card.title
        is SkillCard.Items -> card.title
        is SkillCard.Value -> card.text
        is SkillCard.Launch -> card.title
    }

    companion object {
        const val YES = 1
        const val NO = 2
    }
}
