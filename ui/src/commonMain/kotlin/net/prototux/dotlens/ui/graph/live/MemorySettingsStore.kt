package net.prototux.dotlens.ui.graph.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.dotlens.ui.graph.Outcome
import net.prototux.dotlens.ui.graph.SettingsStore
import net.prototux.dotlens.ui.model.AppSettings

/** Settings for this run only (tests, previews). The apps persist them with [ConfigSettingsStore] (decision D25). */
class MemorySettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
    private val current = MutableStateFlow(initial)
    override val settings: StateFlow<AppSettings> = current.asStateFlow()

    override suspend fun update(transform: (AppSettings) -> AppSettings): Outcome {
        current.update(transform)
        return Outcome.Ok()
    }

    override suspend fun export(): Outcome = Outcome.Unsupported(NOT_SAVED)

    override suspend fun import(): Outcome = Outcome.Unsupported(NOT_SAVED)

    private companion object {
        const val NOT_SAVED = "these settings are not saved to a file"
    }
}
