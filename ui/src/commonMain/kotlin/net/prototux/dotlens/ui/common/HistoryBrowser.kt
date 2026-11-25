package net.prototux.nothingeven.ui.common

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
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
import net.prototux.nothingeven.ui.graph.Outcome
import kotlin.time.Duration.Companion.milliseconds

/** A searchable list of past items and the one opened. [error] says why the list is unavailable. */
data class BrowserUi<S, D>(
    val query: String = "",
    val items: List<S> = emptyList(),
    val error: String? = null,
    val open: D? = null,
)

/**
 * The history pattern of the Even AI screen, for any past-items list: typing is debounced, clearing the
 * search lists everything at once, an item is opened by loading its details. [id] tells which open item a
 * deletion closes.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class HistoryBrowser<S, D, K>(
    private val scope: CoroutineScope,
    private val actions: ActionTracker,
    private val openAction: String,
    private val list: (query: String) -> Flow<List<S>>,
    private val load: suspend (S) -> D?,
    private val id: (D) -> K,
) {
    private val query = MutableStateFlow("")
    private val open = MutableStateFlow<D?>(null)

    private data class Items<T>(val items: List<T> = emptyList(), val error: String? = null)

    private val items = query.map { it.trim() }.distinctUntilChanged()
        .debounce { if (it.isEmpty()) 0.milliseconds else SEARCH_DEBOUNCE }
        .flatMapLatest { q ->
            list(q).map { Items(it) }.catch { e -> emit(Items(error = "History unavailable: ${e.message ?: e::class.simpleName}")) }
        }
        .onStart { emit(Items()) }

    val state: StateFlow<BrowserUi<S, D>> = combine(query, items, open) { q, i, o -> BrowserUi(q, i.items, i.error, o) }
        .stateIn(scope, SharingStarted.Eagerly, BrowserUi())

    fun search(text: String) {
        query.value = text
    }

    fun open(item: S) {
        scope.launch {
            var detail: D? = null
            val outcome = guarded {
                detail = load(item)
                if (detail == null) Outcome.Failed("It is gone") else Outcome.Ok()
            }
            if (outcome is Outcome.Ok) open.value = detail else actions.report(openAction, outcome)
        }
    }

    fun close() {
        open.value = null
    }

    /** Closes the open item when it is [key] (after it was deleted). */
    fun closeIf(key: K) = open.update { o -> o?.takeUnless { id(it) == key } }

    companion object {
        val SEARCH_DEBOUNCE = 300.milliseconds

        /** Newest items listed; older ones are reached by searching. */
        const val LIMIT = 50
    }
}
