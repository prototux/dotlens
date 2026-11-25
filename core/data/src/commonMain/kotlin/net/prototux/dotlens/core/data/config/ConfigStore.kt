package net.prototux.nothingeven.core.data.config

import kotlinx.coroutines.flow.StateFlow

sealed interface ConfigUpdate {
    data class Saved(val config: AppConfig) : ConfigUpdate

    /** The new config breaks a rule ([problems]); nothing was written or published. */
    data class Invalid(val problems: List<String>) : ConfigUpdate

    /** Writing failed; the file and [ConfigStore.config] still hold the previous config. */
    data class WriteFailed(val message: String) : ConfigUpdate
}

/** The live configuration. Features and the UI observe [config]; only [update] changes it. */
interface ConfigStore {
    val config: StateFlow<AppConfig>

    /**
     * Why the file found at start-up was not used (null: it was fine or absent). The store then runs on
     * defaults; the unused file is kept aside on the first [update] instead of being overwritten.
     */
    val loadProblem: ConfigProblem?

    /** Validates, writes atomically, then publishes. Updates are serialised. */
    suspend fun update(transform: (AppConfig) -> AppConfig): ConfigUpdate
}
