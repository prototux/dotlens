package net.prototux.dotlens.ui.graph.live

import net.prototux.dotlens.core.data.SecretStore
import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.core.data.config.PrivateLinks
import net.prototux.dotlens.core.data.debug.DebugBundle
import net.prototux.dotlens.core.providers.ProviderInstances
import net.prototux.dotlens.core.providers.ProviderRegistry
import net.prototux.dotlens.core.providers.settings.SettingType
import net.prototux.dotlens.ui.model.ProviderRef
import net.prototux.dotlens.ui.model.SecretRef

/** Every secret field of every provider in the registry, picked on the Providers screen or not. */
fun ProviderRegistry.secretRefs(): List<SecretRef> = factories.flatMap { f ->
    f.schema.fields.filter { it.type == SettingType.Secret }.map { SecretRef(ProviderRef(f.kind.name, f.id), it.key) }
}

/**
 * The secret fields of the further instances [config] holds (`caldav_account.caldav-2`, D44), which [secretRefs]
 * (one per factory) does not name.
 */
fun ProviderRegistry.instanceSecretRefs(config: AppConfig): List<SecretRef> =
    config.providerSettings().values.keys.filter { ProviderInstances.factoryId(it.id) != it.id }.flatMap { ref ->
        val factory = factories.firstOrNull { it.kind.name == ref.kind && it.id == ProviderInstances.factoryId(ref.id) }
        factory?.schema?.fields.orEmpty().filter { it.type == SettingType.Secret }.map { SecretRef(ref, it.key) }
    }

/**
 * The stored secret values the debug bundle masks (D43): the app's own, the selected providers' usual fields and
 * every declared provider secret ([secretRefs], [instanceSecretRefs]; `terminal` and `decision` are built without
 * a pick). Throws [net.prototux.dotlens.core.data.SecretStoreUnavailableException] when [store] cannot be read:
 * the export then stops rather than mask nothing.
 */
suspend fun debugSecretValues(store: SecretStore, config: AppConfig?, registry: ProviderRegistry): List<String> {
    val refs = registry.secretRefs() + config?.let { registry.instanceSecretRefs(it) }.orEmpty()
    // D55: each private calendar and feed link too, wherever a log line repeats one.
    val links = config?.let { PrivateLinks.of(it).all() }.orEmpty()
    return DebugBundle.secretValues(store, DebugBundle.secretKeys(config, refs.map(::secretKey))) + links
}
