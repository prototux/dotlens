package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef

/**
 * The provider forms' side of the graph. Non-secret values are app settings ([SettingsStore]); secrets go
 * through here to the SecretStore and are never read back into the UI.
 */
interface ProviderConfig {
    /** Every provider compiled into the app, Even-cloud ones included; the screen hides those per the switch. */
    val registry: ProviderRegistry

    /** The secrets stored so far. */
    val storedSecrets: StateFlow<Set<SecretRef>>

    /** Stores [value], or deletes the secret when it is null. Never logs the value. */
    suspend fun setSecret(ref: SecretRef, value: String?): Outcome

    /**
     * Builds [provider] from [values] (as typed, saved or not), [secrets] typed now (by field key) and the
     * stored secrets for the rest, then makes one cheap request through the app's HTTP client (LLM: list models;
     * weather: one forecast; ...). [Outcome.Ok.detail] says what answered.
     */
    suspend fun test(provider: ProviderRef, values: Map<String, SettingValue>, secrets: Map<String, String>): Outcome

    /**
     * Why the network policy would refuse [test] of [provider] with [values] before any request (offline mode, an
     * Even host while the Even cloud is closed to its feature), in plain words; null when it may run. The Providers
     * screen does not test such providers on its own. The default knows no policy.
     */
    fun policyRefusal(provider: ProviderRef, values: Map<String, SettingValue>): String? = null
}
