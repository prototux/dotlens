package net.prototux.nothingeven.core.device.conversate

import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What a cue card is about; the device maps it to its own card styles. */
enum class CueKind {
    /** A term, number or fact that came up. */
    Knowledge,

    /** An answer to a question that was just asked. */
    Question,

    /** What the wearer could say next. */
    Suggest,

    /** Who a named person or company is. */
    People,

    /** Checks a factual claim (a number, a date) instead of explaining it. */
    FactCheck,

    /** A short summary of the conversation so far. */
    Summary,
}

data class CueCard(val id: Int, val kind: CueKind, val title: String, val text: String)

/** One entry of the glasses' prep-note picker; [id] is what the wearer's selection echoes (1-based, 0 = none). */
data class PrepNoteItem(val id: Int, val title: String)

data class PrepNote(val title: String, val text: String)

/** A transcription language the glasses offer in their Conversate menu. */
data class ConversateLanguage(val key: String, val label: String)

/** How the glasses' Conversate screen runs. */
data class ConversateSetup(
    val captions: Boolean = true,
    val cues: Boolean = true,
    /** Cue cards open by themselves. */
    val autoPop: Boolean = true,
    /** The glasses stream their own microphone while the session runs. */
    val glassesMic: Boolean = true,
    /** How long a cue card stays up. */
    val cueDuration: Duration = 10.seconds,
    val languages: List<ConversateLanguage> = emptyList(),
    val language: String? = null,
)

/** What the wearer did on the glasses' Conversate screen. */
sealed interface ConversateRequest {
    /** Conversate was opened from the glasses: the prep-note picker wants its list. */
    data object PrepNotesWanted : ConversateRequest

    data class NoteSelected(val id: Int) : ConversateRequest

    data object NoteSkipped : ConversateRequest

    /** The glasses started a session by themselves. */
    data object Started : ConversateRequest

    /** The glasses closed the session (the wearer, or their own idle timeout); nothing is drawn any more. */
    data object Closed : ConversateRequest

    data object Paused : ConversateRequest

    data object Resumed : ConversateRequest

    /** The wearer asked to end the session; the screen is still up until the phone closes it. */
    data object EndRequested : ConversateRequest

    /** The wearer switched captions or cues on or off; answered with [ConversatePort.interfaceSwitched]. */
    data class SwitchInterface(val captions: Boolean, val cues: Boolean) : ConversateRequest

    /** Answered with [ConversatePort.languageSwitched]. */
    data class SwitchLanguage(val key: String) : ConversateRequest

    /** A cue card was closed after [shown]; [openType] and [closeType] are the device's raw values. */
    data class CueViewed(val id: Int, val shown: Duration, val openType: Int, val closeType: Int) : ConversateRequest

    /** The device refused something the phone sent, unprompted. */
    data class Refused(val code: Int?) : ConversateRequest
}

/**
 * The glasses' own Conversate screen (captions, cue cards, prep notes), found like any port
 * (`driver.port(ConversatePort)`). The device draws everything; the phone feeds text. Every call returns the
 * device's answer and never throws.
 */
interface ConversatePort : Port {
    val requests: Flow<ConversateRequest>

    /** Answers [ConversateRequest.PrepNotesWanted]; [setup] is the menu the picker shows next to the list. */
    suspend fun prepNotes(notes: List<PrepNoteItem>, setup: ConversateSetup): PortResult

    /** Opens the session, then sends [note] for the glasses to show. */
    suspend fun start(setup: ConversateSetup, note: PrepNote?): PortResult

    /** A live caption: [final] false replaces the growing line, true commits it. */
    suspend fun caption(text: String, final: Boolean): PortResult

    suspend fun cue(card: CueCard): PortResult

    /** Changes a running session's settings. */
    suspend fun configure(setup: ConversateSetup): PortResult

    suspend fun interfaceSwitched(captions: Boolean, cues: Boolean, accepted: Boolean): PortResult

    suspend fun languageSwitched(accepted: Boolean): PortResult

    suspend fun close(): PortResult

    companion object Key : PortKey<ConversatePort>("conversate")
}
