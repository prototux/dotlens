package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CancellationException
import net.prototux.nothingeven.core.data.SecretKeys
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.BuildResult
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef
import kotlin.jvm.Synchronized

/** Built, or why not ("needs base_url", "not in this build"). */
sealed interface ProviderBuild<out P> {
    data class Ok<P>(val provider: P) : ProviderBuild<P>

    data class Missing(val why: String) : ProviderBuild<Nothing>
}

/**
 * Builds providers from the registry with their saved values plus their secrets. Each provider gets its own
 * client (cached by the provider's id, so each keeps its own timeouts and plugins), opened on behalf of the
 * feature that uses it so the net policy's Even-cloud toggle applies ([FeatureHttp]).
 */
class ProviderBuilder(
    val registry: ProviderRegistry,
    private val secrets: SecretStore,
    private val http: HttpFactory,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val clients = mutableMapOf<FeatureId, SharedClients>()

    fun factory(ref: ProviderRef, evenCloud: Boolean): ProviderFactory<*, *>? =
        registry.factories.firstOrNull { it.kind.name == ref.kind && it.id == ref.id && (!it.evenCloud || evenCloud) }

    /**
     * [values] as saved (or typed in a form), [typedSecrets] typed now by field key; the stored secrets fill the
     * rest. A missing secret is simply left out, so a provider that needs one reports it as missing.
     */
    suspend fun build(
        ref: ProviderRef,
        values: Map<String, SettingValue>,
        feature: FeatureId,
        evenCloud: Boolean = false,
        typedSecrets: Map<String, String> = emptyMap(),
    ): ProviderBuild<Provider> {
        val factory = factory(ref, evenCloud) ?: return ProviderBuild.Missing("${ref.kind} '${ref.id}' is not in this build")
        val raw = values.toMutableMap()
        for (field in factory.schema.fields.filter { it.type == SettingType.Secret }) {
            val secret = typedSecrets[field.key]?.takeIf { it.isNotEmpty() } ?: stored(SecretRef(ref, field.key))
            if (secret != null) raw[field.key] = SettingValue.Text(secret) else raw.remove(field.key)
        }
        return when (val r = factory.build(raw, clientsFor(feature))) {
            is BuildResult.Built -> ProviderBuild.Ok(r.provider)
            is BuildResult.Invalid -> ProviderBuild.Missing("${ref.kind} '${ref.id}' needs ${r.errors.joinToString { "${it.key} (${it.message})" }}")
        }
    }

    /** A locked or broken store (no passphrase given) leaves the secret out; the provider then says what it lacks. */
    private suspend fun stored(ref: SecretRef): String? = try {
        secrets.get(secretKey(ref))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("secrets: ${secretKey(ref)} unreadable (${e::class.simpleName})")
        null
    }

    @Synchronized
    private fun clientsFor(feature: FeatureId): HttpFactory = clients.getOrPut(feature) { SharedClients(FeatureHttp(feature, http)) }

    @Synchronized
    override fun close() {
        clients.values.forEach { it.close() }
        clients.clear()
    }
}

/**
 * Where a provider secret is kept. The API keys of the config's own sections keep the names v1 import writes
 * (`llm.api_key`, `weather.api_key`, ...); any other secret field is `providers.<kind>.<id>.<key>`.
 */
fun secretKey(ref: SecretRef): String {
    val section = SECTIONS[ref.provider.kind]
    return if (section != null && ref.key == "api_key") SecretKeys.apiKey(section) else "providers.${ref.provider.kind}.${ref.provider.id}.${ref.key}"
}

private val SECTIONS = mapOf("llm" to "llm", "stt" to "stt", "tts" to "tts", "translate" to "translate", "search" to "search", "weather" to "weather")

/**
 * The provider config.toml configures under [ref] (the Providers screen's values, typed sections included, plus
 * the stored secrets), built on behalf of [feature] with its Even-cloud switch.
 */
suspend fun ProviderBuilder.fromConfig(c: AppConfig, ref: ProviderRef, feature: FeatureId): ProviderBuild<Provider> =
    build(ref, c.providerSettings().values(ref), feature, feature in c.netSettings().evenCloudFeatures)
