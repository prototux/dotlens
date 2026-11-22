package net.prototux.nothingeven.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.prototux.nothingeven.platform.desktop.ui.notify.DesktopNotification
import net.prototux.nothingeven.platform.desktop.ui.notify.DesktopNotifier
import net.prototux.nothingeven.ui.graph.AiSessionSummary
import net.prototux.nothingeven.ui.graph.AiTurnEntry
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.NoteConflict

/**
 * Desktop notifications for what the phone would tell the user while the app is in the background: a new Even
 * AI answer, a new notes conflict. Nothing is shown while [userIsLooking] (the window has the focus): the
 * screens show it already. What existed at start-up is not announced.
 */
internal class DesktopAlerts(
    private val sessions: Flow<List<AiSessionSummary>>,
    private val turns: suspend (Long) -> List<AiTurnEntry>,
    private val conflicts: Flow<List<NoteConflict>>,
    private val userIsLooking: () -> Boolean,
    private val show: (DesktopNotification) -> Unit,
) {
    fun start(scope: CoroutineScope): Job = scope.launch {
        launch { watchAnswers() }
        launch { watchConflicts() }
    }

    private suspend fun watchAnswers() {
        var seen: Pair<Long, Int>? = null
        var first = true
        sessions.map { it.firstOrNull()?.let { s -> s.id to s.turns } }.distinctUntilChanged().collect { newest ->
            val before = seen
            seen = newest
            if (first) {
                first = false
                return@collect
            }
            if (newest == null || (before != null && newest.first == before.first && newest.second <= before.second)) return@collect
            if (userIsLooking()) return@collect
            val turn = turns(newest.first).lastOrNull() ?: return@collect
            show(DesktopNotification(EVEN_AI, "Even AI: ${turn.question.oneLine(QUESTION_CHARS)}", turn.answer))
        }
    }

    private suspend fun watchConflicts() {
        var seen: Set<String>? = null
        conflicts.collect { list ->
            val ids = list.map { it.id }.toSet()
            val fresh = seen?.let { old -> list.filter { it.id !in old } }.orEmpty()
            // Settled ones leave the set, so the same note conflicting again is announced again.
            seen = ids
            if (fresh.isEmpty() || userIsLooking()) return@collect
            show(conflictNotice(fresh))
        }
    }

    companion object {
        const val EVEN_AI = "even-ai"
        const val NOTES_CONFLICT = "notes-conflict"
        private const val QUESTION_CHARS = 60

        fun conflictNotice(fresh: List<NoteConflict>): DesktopNotification {
            val title = fresh.singleOrNull()?.let { "Notes: “${it.title.oneLine(QUESTION_CHARS)}” changed in two places" }
                ?: "Notes: ${fresh.size} notes changed in two places"
            return DesktopNotification(NOTES_CONFLICT, title, "Open Notes to keep your copy, the other one or both. Nothing was merged or dropped.")
        }

        /** Wires the alerts to [graph]'s Even AI history and notes back-end. */
        fun of(graph: AppGraph, userIsLooking: () -> Boolean, show: (DesktopNotification) -> Unit) = DesktopAlerts(
            sessions = graph.assistant.history.sessions(query = "", limit = 1),
            turns = graph.assistant.history::turns,
            conflicts = graph.apps.notes.conflicts,
            userIsLooking = userIsLooking,
            show = show,
        )

        private fun String.oneLine(max: Int): String {
            val flat = replace(Regex("\\s+"), " ").trim()
            return if (flat.length <= max) flat else flat.take(max - 1).trimEnd() + "…"
        }
    }
}

/**
 * The notification route: the desktop's notification server when there is one, else the tray icon's balloon
 * ([fallback], set while the tray is shown), else only the log.
 */
internal class NotificationRoute(private val primary: DesktopNotifier?, private val log: (String) -> Unit) : AutoCloseable {
    @Volatile
    var fallback: ((DesktopNotification) -> Boolean)? = null

    fun show(n: DesktopNotification) {
        if (primary?.show(n) == true) return
        if (fallback?.invoke(n) == true) return
        log("notification not shown (no notification server or tray): ${n.title}")
    }

    override fun close() {
        primary?.close()
    }
}
