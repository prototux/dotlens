package net.prototux.dotlens.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.core.data.config.ConfigStore
import net.prototux.dotlens.core.data.config.ConfigUpdate
import net.prototux.dotlens.core.device.SettingChange
import net.prototux.dotlens.ui.graph.Outcome
import net.prototux.dotlens.ui.graph.SettingsStore
import net.prototux.dotlens.ui.model.AppSettings

/** The platform half of export/import: where the bundle goes and which file to read (:core:data `ConfigBundle`). */
interface ConfigTransfer {
    suspend fun export(): Outcome
    suspend fun import(): Outcome
}

/** Remembers a glasses setting the user applied, so it is applied again on the next connect. */
fun interface GlassesSettingsMemory {
    suspend fun remember(change: SettingChange): Outcome
}

/**
 * The screens' settings persisted in config.toml through [store] (decision D25). [settings] is the screens'
 * view of [config]; an edit is mapped back with [withSettings], so keys the screens do not show are kept. An
 * edit the config rejects (validation, disk) leaves both unchanged and comes back as [Outcome.Failed].
 */
class ConfigSettingsStore(
    private val store: ConfigStore,
    scope: CoroutineScope,
    private val transfer: ConfigTransfer? = null,
) : SettingsStore, GlassesSettingsMemory {
    private val current = MutableStateFlow(store.config.value.toSettings())

    override val settings: StateFlow<AppSettings> = current.asStateFlow()

    /** Everything the features, providers and net policy read. */
    val config: StateFlow<AppConfig> get() = store.config

    init {
        // Changes made past this store (an import) reach the screens too.
        scope.launch { store.config.collect { current.value = it.toSettings() } }
    }

    override suspend fun update(transform: (AppSettings) -> AppSettings): Outcome =
        updateConfig { c -> c.withSettings(transform(c.toSettings())) }

    /** For settings the screens' [AppSettings] does not hold (Even AI backend, locations, ...). */
    suspend fun updateConfig(transform: (AppConfig) -> AppConfig): Outcome = when (val r = store.update(transform)) {
        is ConfigUpdate.Saved -> {
            current.value = r.config.toSettings()
            Outcome.Ok()
        }
        is ConfigUpdate.Invalid -> Outcome.Failed("Not saved: ${r.problems.joinToString("; ")}")
        is ConfigUpdate.WriteFailed -> Outcome.Failed("Not saved: ${r.message}")
    }

    override suspend fun remember(change: SettingChange): Outcome = updateConfig { it.remember(change) }

    override val canTransfer: Boolean get() = transfer != null

    override suspend fun export(): Outcome = transfer?.export() ?: Outcome.Unsupported(NO_TRANSFER)

    override suspend fun import(): Outcome = transfer?.import() ?: Outcome.Unsupported(NO_TRANSFER)

    private companion object {
        const val NO_TRANSFER = "export and import are not available in this build"
    }
}
