package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.ProviderConfig
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef

/**
 * The Providers screen's secrets and test button. Secrets go straight to [secrets] under [secretKey]; which ones
 * exist is found by asking the store for every secret field of every provider (stores have no listing).
 * [feature] gives the id a provider's test request is made for (net policy, Even-cloud toggles).
 */
class LiveProviderConfig(
    private val builder: ProviderBuilder,
    private val secrets: SecretStore,
    private val feature: (ProviderRef) -> FeatureId,
) : ProviderConfig {
    override val registry: ProviderRegistry get() = builder.registry

    private val stored = MutableStateFlow<Set<SecretRef>>(emptySet())
    override val storedSecrets: StateFlow<Set<SecretRef>> = stored.asStateFlow()

    /** Reads which secrets exist; call once at start (the store may prompt for its passphrase). */
    suspend fun refresh() {
        stored.value = allSecretRefs().filterTo(mutableSetOf()) { ref -> guard { secrets.get(secretKey(ref)) } != null }
    }

    override suspend fun setSecret(ref: SecretRef, value: String?): Outcome = try {
        if (value.isNullOrEmpty()) secrets.delete(secretKey(ref)) else secrets.put(secretKey(ref), value)
        stored.value = if (value.isNullOrEmpty()) stored.value - ref else stored.value + ref
        Outcome.Ok()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The value itself is never part of the message.
        Outcome.Failed("The secret store refused it: ${e.message ?: e::class.simpleName}")
    }

    override suspend fun test(provider: ProviderRef, values: Map<String, SettingValue>, secrets: Map<String, String>): Outcome =
        when (val b = builder.build(provider, values, feature(provider), evenCloud = true, typedSecrets = secrets)) {
            is ProviderBuild.Missing -> Outcome.Failed(b.why)
            is ProviderBuild.Ok -> when (val p = b.provider) {
                is ConnectionTest -> when (val r = p.testConnection()) {
                    is ProviderResult.Ok -> Outcome.Ok(r.value)
                    is ProviderResult.Failed -> Outcome.Failed(r.error.message)
                }
                else -> Outcome.Unsupported("${provider.id} has no connection test; it is tried on its first use")
            }
        }

    private fun allSecretRefs(): List<SecretRef> = registry.factories.flatMap { f ->
        f.schema.fields.filter { it.type == SettingType.Secret }.map { SecretRef(ProviderRef(f.kind.name, f.id), it.key) }
    }

    private suspend fun <T> guard(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
