package net.prototux.nothingeven.core.device

import kotlinx.coroutines.flow.Flow
import kotlin.jvm.JvmInline

@JvmInline
value class TurnId(val value: Int)

data class Suggestion(val id: Int, val text: String)

/** A tool result shown as a card; [actions] are the labels the user can pick. */
data class SkillCard(val id: String, val title: String, val body: String, val actions: List<String> = emptyList())

sealed interface EvenAiRequest {
    data class HistoryPage(val page: Int) : EvenAiRequest
    data class SuggestionConfirm(val suggestionId: Int) : EvenAiRequest
    data class SkillAction(val cardId: String, val action: Int) : EvenAiRequest
    data class SkillCancel(val cardId: String) : EvenAiRequest
    data class SkillTimeout(val cardId: String) : EvenAiRequest
    /** 2.4.1 `EvenAiLongPressRelease` short/long. */
    data class LongPressRelease(val long: Boolean) : EvenAiRequest
}

/** The glasses' native assistant screen, fed by our providers. */
interface EvenAiPort : Port {
    val requests: Flow<EvenAiRequest>

    /** Show the user's question; [replaceFrom] rewrites the text from that offset (live transcription). */
    suspend fun ask(turn: TurnId, text: String, replaceFrom: Int? = null): PortResult

    suspend fun reply(turn: TurnId, chunk: String, final: Boolean): PortResult

    suspend fun skill(card: SkillCard): PortResult

    suspend fun home(greeting: String, suggestions: List<Suggestion>): PortResult

    suspend fun exit(): PortResult

    companion object Key : PortKey<EvenAiPort>("evenAi")
}
