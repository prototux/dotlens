package net.prototux.nothingeven.ui.common

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.SettingsStore
import net.prototux.nothingeven.ui.model.AppSettings

/**
 * Applies settings edits without de-duplicating them (every toggle counts, unlike [ActionTracker.run]);
 * only failures are reported. [then] runs after a successful edit (e.g. pushing the result to the glasses).
 */
class SettingsEditor(
    private val store: SettingsStore,
    private val actions: ActionTracker,
    private val scope: CoroutineScope,
) {
    fun edit(name: String, then: (() -> Unit)? = null, transform: (AppSettings) -> AppSettings) {
        scope.launch {
            when (val outcome = guarded { store.update(transform) }) {
                is Outcome.Ok -> then?.invoke()
                else -> actions.report(name, outcome)
            }
        }
    }
}
