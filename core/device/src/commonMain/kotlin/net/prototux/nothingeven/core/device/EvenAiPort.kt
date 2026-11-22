package net.prototux.nothingeven.core.device

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlin.jvm.JvmInline
import kotlin.time.Duration
import kotlin.time.Instant

/** One question and its answer. */
@JvmInline
value class TurnId(val value: Long)

/** One message of a turn: the question, the answer or a card. [id] is its history record id. */
data class TurnRef(val turn: TurnId, val id: Long)

data class Suggestion(val id: Int, val text: String)

/** The assistant's settings on the device. [autoExit] null leaves the device default. */
data class EvenAiConfig(val wakeWord: Boolean, val autoExit: Duration? = null)

/** What this device's assistant screen can draw beyond question and answer text. */
data class EvenAiAbilities(val cards: Boolean, val home: Boolean, val history: Boolean, val turnIds: Boolean) {
    companion object {
        val Basic = EvenAiAbilities(cards = false, home = false, history = false, turnIds = false)
        val Full = EvenAiAbilities(cards = true, home = true, history = true, turnIds = true)
    }
}

/** The device's own error texts. */
enum class AiPrompt {
    NetworkError, Disconnected, ServerError, NotUnderstood, Unsupported, AudioError, SpeechServerError,
    AiServerError, ActionFailed,
}

/** The apps a [SkillCard.Launch] can open. */
enum class CardApp { Conversate, Translate, Navigate, Teleprompt, EvenHub, Terminal, EvenAi, QuickList, Notifications }

data class CardOption(val id: Int, val text: String)

data class TodoEntry(val title: String, val due: String? = null, val done: Boolean = false)

data class EventEntry(val title: String, val time: String, val location: String? = null)

sealed interface CardList {
    data class Texts(val items: List<String>, val details: List<String> = emptyList()) : CardList
    data class Todos(val items: List<TodoEntry>) : CardList
    data class Events(val items: List<EventEntry>) : CardList
}

sealed interface CardValue {
    data class Brightness(val percent: Int) : CardValue
    data class Distance(val step: Step) : CardValue {
        enum class Step { Near, Middle, Far }
    }
    data class Height(val level: Int) : CardValue
}

/**
 * A structured result on the assistant screen (2.4.1 skill UIs). [instance] is echoed by the device when the
 * wearer confirms, cancels or lets a [Choice] time out.
 */
sealed interface SkillCard {
    val instance: Int

    data class Choice(
        override val instance: Int,
        val title: String,
        val detail: String,
        val options: List<CardOption>,
        val multiple: Boolean = false,
    ) : SkillCard

    data class Items(override val instance: Int, val title: String, val list: CardList) : SkillCard

    data class Value(override val instance: Int, val text: String, val value: CardValue) : SkillCard

    data class Launch(override val instance: Int, val app: CardApp, val title: String, val detail: String = "") : SkillCard
}

enum class HistoryDirection { Latest, Older, Newer }

/** The device asks for a page of history; [anchor] is 0 or an id from an earlier page. */
data class HistoryQuery(val requestId: Int, val direction: HistoryDirection, val anchor: Long, val max: Int)

sealed interface HistoryItem {
    data class Topic(
        val id: Long,
        val anchor: Long,
        val title: String,
        val start: Instant,
        val end: Instant,
        val records: Int,
        val timeText: String,
    ) : HistoryItem

    data class Question(val ref: TurnRef, val at: Instant, val text: String) : HistoryItem

    data class Answer(val ref: TurnRef, val at: Instant, val text: String) : HistoryItem
}

data class HistoryPage(
    val items: List<HistoryItem>,
    val hasOlder: Boolean,
    val hasNewer: Boolean,
    val failed: Boolean = false,
)

/** What the wearer does on the assistant screen. Wake-ups and long-press releases are [AiTrigger] events. */
sealed interface EvenAiRequest {
    /** The wearer closed the screen, or the device did (auto exit, heartbeat lost). */
    data object Closed : EvenAiRequest

    /** The device's own voice detection heard the end of speech, or nothing at all ([timedOut]). */
    data class SpeechEnded(val timedOut: Boolean) : EvenAiRequest

    /** Scroll, tap or the end of the typewriter: the wearer is still reading. */
    data object Activity : EvenAiRequest

    data object HomeRequested : EvenAiRequest
    data class SuggestionConfirm(val suggestionId: Int) : EvenAiRequest
    data class SkillConfirm(val instance: Int, val selected: List<Int>) : EvenAiRequest
    data class SkillCancel(val instance: Int) : EvenAiRequest
    data class SkillTimeout(val instance: Int) : EvenAiRequest
    data class History(val query: HistoryQuery) : EvenAiRequest
    data class DeleteRecord(val id: Long) : EvenAiRequest
    data class DeleteTopic(val id: Long) : EvenAiRequest
}

/**
 * The glasses' native assistant screen, fed by our providers. Calls that need what [abilities] lacks return
 * [PortResult.Unsupported]; the caller then falls back to text.
 */
interface EvenAiPort : Port {
    val requests: Flow<EvenAiRequest>
    val abilities: StateFlow<EvenAiAbilities>

    suspend fun configure(config: EvenAiConfig): PortResult

    /** Opens (or re-opens) the screen in its listening state; answers the device's wake-up. */
    suspend fun open(): PortResult

    /** Listening is over and the answer is on its way. */
    suspend fun thinking(): PortResult

    /** The question so far, in full; the port sends only what changed when the device can edit in place. */
    suspend fun ask(ref: TurnRef, text: String): PortResult

    /** The next piece of the answer; the port paces and splits it. [final] ends the answer. */
    suspend fun reply(ref: TurnRef, chunk: String, final: Boolean): PortResult

    suspend fun skill(ref: TurnRef, card: SkillCard): PortResult

    suspend fun prompt(ref: TurnRef?, prompt: AiPrompt): PortResult

    suspend fun home(greeting: String, suggestions: List<Suggestion>): PortResult

    suspend fun history(query: HistoryQuery, page: HistoryPage): PortResult

    /** Adds or updates one topic in the device's history list. */
    suspend fun topic(topic: HistoryItem.Topic): PortResult

    suspend fun exit(): PortResult

    companion object Key : PortKey<EvenAiPort>("evenAi")
}
