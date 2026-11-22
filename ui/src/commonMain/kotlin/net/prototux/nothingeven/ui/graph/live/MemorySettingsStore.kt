package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.SettingsStore
import net.prototux.nothingeven.ui.model.AppSettings

/**
 * Settings for this run only: the mapping of the screens' settings to the TOML config (:core:data, D5) is
 * the architect's data-model call (decision I24), so nothing is written yet.
 */
class MemorySettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
    private val current = MutableStateFlow(initial)
    override val settings: StateFlow<AppSettings> = current.asStateFlow()

    override suspend fun update(transform: (AppSettings) -> AppSettings): Outcome {
        current.update(transform)
        return Outcome.Ok()
    }

    override suspend fun export(): Outcome = Outcome.Unsupported(CONFIG_PENDING)

    override suspend fun import(): Outcome = Outcome.Unsupported(CONFIG_PENDING)

    private companion object {
        const val CONFIG_PENDING = "saving the settings to config.toml waits on the settings-to-config mapping"
    }
}
