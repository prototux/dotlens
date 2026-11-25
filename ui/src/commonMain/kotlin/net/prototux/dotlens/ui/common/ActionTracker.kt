package net.prototux.nothingeven.ui.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.nothingeven.ui.graph.Outcome

/** The last finished action and its result, shown by the screen until dismissed or replaced. */
data class Notice(val action: String, val outcome: Outcome)

data class ActionStatus(val running: Set<String> = emptySet(), val last: Notice? = null) {
    fun isRunning(action: String): Boolean = action in running
}

/**
 * Runs the user's one-shot actions in [scope]: at most one per name at a time, exceptions reported as
 * [Outcome.Failed] instead of crashing the screen.
 */
class ActionTracker(private val scope: CoroutineScope) {
    private val state = MutableStateFlow(ActionStatus())
    val status: StateFlow<ActionStatus> = state.asStateFlow()

    /** The newest block per action waiting for [runLatest]; older waiting ones are replaced. */
    private val latest = MutableStateFlow<Map<String, suspend () -> Outcome>>(emptyMap())

    /** Returns false (and does nothing) while an action of the same name is still running. */
    fun run(action: String, block: suspend () -> Outcome): Boolean {
        var started = false
        state.update {
            started = action !in it.running
            if (started) it.copy(running = it.running + action) else it
        }
        if (!started) return false
        scope.launch {
            var outcome: Outcome? = null
            try {
                outcome = guarded(block)
            } finally {
                state.update { s -> s.copy(running = s.running - action, last = outcome?.let { Notice(action, it) } ?: s.last) }
                // A runLatest that arrived after the drain's last look but before `running` was cleared.
                if (action in latest.value) run(action) { drainLatest(action) }
            }
        }
        return true
    }

    /**
     * Like [run], but a call while the action runs is not dropped: it runs afterwards, and of several such
     * calls only the newest (a slider's final value) runs.
     */
    fun runLatest(action: String, block: suspend () -> Outcome) {
        latest.update { it + (action to block) }
        run(action) { drainLatest(action) }
    }

    private suspend fun drainLatest(action: String): Outcome {
        var outcome: Outcome = Outcome.Ok()
        while (true) {
            var next: (suspend () -> Outcome)? = null
            latest.update {
                next = it[action]
                it - action
            }
            outcome = guarded(next ?: return outcome)
        }
    }

    /** Reports a result produced elsewhere (a settings edit that failed). */
    fun report(action: String, outcome: Outcome) = state.update { it.copy(last = Notice(action, outcome)) }

    fun dismiss() = state.update { it.copy(last = null) }
}

/** Runs [block], turning an exception into [Outcome.Failed]; cancellation still propagates. */
suspend fun guarded(block: suspend () -> Outcome): Outcome = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Outcome.Failed(e.message ?: e::class.simpleName ?: "error")
}
