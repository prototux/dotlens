package net.prototux.nothingeven.ui.evenai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.common.guarded
import net.prototux.nothingeven.ui.graph.AiSessionSummary
import net.prototux.nothingeven.ui.graph.AiTurnEntry
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.AskEvent
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Readiness
import net.prototux.nothingeven.ui.model.AssistantBackendId
import net.prototux.nothingeven.ui.model.EvenAiSettings
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.SuggestionSource
import net.prototux.nothingeven.ui.model.searchEngineProblem
import net.prototux.nothingeven.ui.providers.ProvidersModel
import kotlin.time.Duration.Companion.milliseconds

data class BackendOption(val id: AssistantBackendId, val available: Boolean, val readiness: Readiness?)

/** The typed test question and what came back. */
data class AskUi(
    val running: Boolean = false,
    val question: String = "",
    val reply: String = "",
    val steps: List<String> = emptyList(),
    val result: Outcome? = null,
)

data class OpenSession(val summary: AiSessionSummary, val turns: List<AiTurnEntry>)

data class HistoryUi(
    val query: String = "",
    val sessions: List<AiSessionSummary> = emptyList(),
    val error: String? = null,
    val open: OpenSession? = null,
)

data class EvenAiUi(
    val settings: EvenAiSettings = EvenAiSettings(),
    /** Even AI is on in Settings > Features. */
    val enabled: Boolean = true,
    val backends: List<BackendOption> = emptyList(),
    val ask: AskUi = AskUi(),
    val history: HistoryUi = HistoryUi(),
    val actions: ActionStatus = ActionStatus(),
)

/**
 * Even AI: which backend answers, its glasses-side settings, the conversation history (search by text) and a
 * typed question that runs the same pipeline as a spoken one.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class EvenAiModel(private val graph: AppGraph, private val scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val assistant = graph.assistant
    private val askState = MutableStateFlow(AskUi())
    private val query = MutableStateFlow("")
    private val open = MutableStateFlow<OpenSession?>(null)

    /** The providers Even AI uses, for the screen's link to Providers (D41). */
    val providers = ProvidersModel(graph, scope, PROVIDER_KINDS)
    private var askJob: Job? = null

    private data class SessionList(val items: List<AiSessionSummary> = emptyList(), val error: String? = null)

    /** Typing is debounced; clearing the search lists everything at once. */
    private val sessions = query.map { it.trim() }.distinctUntilChanged()
        .debounce { if (it.isEmpty()) 0.milliseconds else SEARCH_DEBOUNCE }
        .flatMapLatest { q ->
            assistant.history.sessions(q, HISTORY_LIMIT).map { SessionList(it) }
                .catch { e -> emit(SessionList(error = "History unavailable: ${e.message ?: e::class.simpleName}")) }
        }
        .onStart { emit(SessionList()) }

    private val history = combine(query, sessions, open) { q, list, o -> HistoryUi(q, list.items, list.error, o) }

    val state: StateFlow<EvenAiUi> =
        combine(graph.settings.settings, assistant.readiness, askState, history, actions.status) { s, ready, ask, h, a ->
            EvenAiUi(
                settings = s.evenAi,
                enabled = s.feature(Feature.EvenAi).enabled,
                backends = AssistantBackendId.entries.map { BackendOption(it, it in assistant.backends, ready[it]) },
                ask = ask,
                history = h,
                actions = a,
            )
        }.stateIn(scope, SharingStarted.Eagerly, EvenAiUi(settings = graph.settings.settings.value.evenAi))

    /** Ignored for a backend this build cannot run. */
    fun setBackend(id: AssistantBackendId) {
        if (id in assistant.backends) edit { it.copy(backend = id) }
    }

    fun setSuggestionSource(source: SuggestionSource, on: Boolean) = edit { it.withSource(source, on) }

    fun setAutoExit(seconds: Int) {
        if (seconds in EvenAiSettings.AUTO_EXIT_CHOICES) edit { it.copy(autoExitSeconds = seconds) }
    }

    /** Blank turns web search off; anything else must be an http(s) URL. */
    fun setSearchEngineUrl(url: String) {
        val problem = searchEngineProblem(url)
        if (problem != null) actions.report(SAVE, Outcome.Failed(problem)) else edit { it.copy(searchEngineUrl = url.trim()) }
    }

    fun search(text: String) {
        query.value = text
    }

    fun openSession(summary: AiSessionSummary) {
        scope.launch {
            var turns: List<AiTurnEntry> = emptyList()
            val outcome = guarded {
                turns = assistant.history.turns(summary.id)
                Outcome.Ok()
            }
            if (outcome is Outcome.Ok) open.value = OpenSession(summary, turns) else actions.report(OPEN, outcome)
        }
    }

    fun closeSession() {
        open.value = null
    }

    fun deleteSession(id: Long) = actions.run(DELETE) {
        assistant.history.delete(id).also { if (it is Outcome.Ok) open.update { o -> o?.takeUnless { o.summary.id == id } } }
    }

    /** One question at a time; a blank one is refused here, without a request. */
    fun ask(question: String) {
        val q = question.trim()
        val refusal = when {
            q.isEmpty() -> "Type a question first"
            !state.value.enabled -> "Even AI is turned off in Settings > Features"
            else -> null
        }
        if (refusal != null) {
            actions.report(ASK, Outcome.Failed(refusal))
            return
        }
        if (askJob?.isActive == true) return
        askState.value = AskUi(running = true, question = q)
        askJob = scope.launch {
            var done: Outcome? = null
            val outcome = guarded {
                assistant.ask(q).collect { e ->
                    when (e) {
                        is AskEvent.Reply -> askState.update { it.copy(reply = it.reply + e.chunk) }
                        is AskEvent.Step -> askState.update { it.copy(steps = it.steps + e.text) }
                        is AskEvent.Done -> done = e.outcome
                    }
                }
                done ?: Outcome.Failed("The assistant stopped without an answer")
            }
            askState.update { it.copy(running = false, result = outcome) }
        }
    }

    fun cancelAsk() {
        if (askJob?.isActive != true) return
        askJob?.cancel()
        askState.update { it.copy(running = false, result = Outcome.Failed("Cancelled")) }
    }

    fun dismissNotice() = actions.dismiss()

    private fun edit(change: (EvenAiSettings) -> EvenAiSettings) = editor.edit(SAVE) { it.copy(evenAi = change(it.evenAi)) }

    companion object {
        const val SAVE = "Save Even AI settings"
        const val ASK = "Ask"
        const val OPEN = "Open conversation"
        const val DELETE = "Delete conversation"

        /** Newest conversations listed; older ones are reached by searching. */
        const val HISTORY_LIMIT = 50

        /** Speech to text, language model, text to speech, web search, the lapin server. */
        val PROVIDER_KINDS = listOf("stt", "llm", "tts", "search", "assistant")
        val SEARCH_DEBOUNCE = 300.milliseconds
    }
}
