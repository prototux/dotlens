package net.prototux.nothingeven.ui.apps.conversate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.BrowserUi
import net.prototux.nothingeven.ui.common.HistoryBrowser
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.ConversateSession
import net.prototux.nothingeven.ui.graph.ConversateSessionSummary
import net.prototux.nothingeven.ui.graph.Outcome

data class ConversateHistoryUi(
    val history: BrowserUi<ConversateSessionSummary, ConversateSession> = BrowserUi(),
    val actions: ActionStatus = ActionStatus(),
)

/** Past Conversate sessions: transcript, cues (with dwell time), summary and insights; action items to QuickList. */
class ConversateHistoryModel(graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val backend = graph.apps.conversate
    private val browser = HistoryBrowser(
        scope, actions, OPEN,
        list = { q -> backend.sessions(q, HistoryBrowser.LIMIT) },
        load = { s: ConversateSessionSummary -> backend.session(s.id) },
        id = { s: ConversateSession -> s.summary.id },
    )

    val state: StateFlow<ConversateHistoryUi> = combine(browser.state, actions.status) { h, a -> ConversateHistoryUi(h, a) }
        .stateIn(scope, SharingStarted.Eagerly, ConversateHistoryUi())

    fun search(text: String) = browser.search(text)
    fun open(item: ConversateSessionSummary) = browser.open(item)
    fun close() = browser.close()

    fun delete(id: Long) = actions.run(DELETE) { backend.deleteSession(id).also { if (it is Outcome.Ok) browser.closeIf(id) } }

    fun actionItemsToQuickList(id: Long) = actions.run(TO_QUICKLIST) { backend.actionItemsToQuickList(id) }

    fun dismissNotice() = actions.dismiss()

    companion object {
        const val OPEN = "Open session"
        const val DELETE = "Delete session"
        const val TO_QUICKLIST = "Add action items to QuickList"
    }
}
