package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.ConfigProblem
import net.prototux.nothingeven.core.data.config.ConfigStore
import net.prototux.nothingeven.core.data.config.ConfigUpdate
import net.prototux.nothingeven.core.data.config.problems

/** A [ConfigStore] that validates like the file store and writes nowhere; [failWrites] simulates a full disk. */
internal class MemoryConfigStore(initial: AppConfig = AppConfig()) : ConfigStore {
    private val state = MutableStateFlow(initial)
    override val config: StateFlow<AppConfig> = state
    override val loadProblem: ConfigProblem? = null
    var failWrites = false
    var writes = 0

    override suspend fun update(transform: (AppConfig) -> AppConfig): ConfigUpdate {
        val next = transform(state.value)
        val problems = next.problems()
        if (problems.isNotEmpty()) return ConfigUpdate.Invalid(problems)
        if (failWrites) return ConfigUpdate.WriteFailed("disk full")
        writes++
        state.value = next
        return ConfigUpdate.Saved(next)
    }
}
