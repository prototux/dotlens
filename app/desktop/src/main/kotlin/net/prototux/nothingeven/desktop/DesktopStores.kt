package net.prototux.nothingeven.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.SettingsStore
import net.prototux.nothingeven.ui.model.AppSettings
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Settings for this run only: the mapping of the screens' settings to the TOML config (:core:data, D5) is
 * the architect's data-model call (decision I24), so nothing is written yet.
 */
internal class MemorySettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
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

/** `$XDG_DATA_HOME/nothingeven`, else `~/.local/share/nothingeven` (XDG Base Directory spec). */
internal fun dataDir(env: (String) -> String? = System::getenv): Path {
    val base = env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
        ?: Paths.get(System.getProperty("user.home"), ".local", "share")
    return base.resolve("nothingeven")
}
