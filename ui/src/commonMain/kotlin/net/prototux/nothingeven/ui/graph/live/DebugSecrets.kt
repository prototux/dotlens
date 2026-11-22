package net.prototux.nothingeven.ui.graph.live

import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.debug.DebugBundle
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef

/** Every secret field of every provider in the registry, picked on the Providers screen or not. */
fun ProviderRegistry.secretRefs(): List<SecretRef> = factories.flatMap { f ->
    f.schema.fields.filter { it.type == SettingType.Secret }.map { SecretRef(ProviderRef(f.kind.name, f.id), it.key) }
}

/**
 * The stored secret values the debug bundle masks (D43): the app's own, the selected providers' usual fields and
 * every declared provider secret ([secretRefs]; `terminal` and `decision` are built without a pick). Throws
 * [net.prototux.nothingeven.core.data.SecretStoreUnavailableException] when [store] cannot be read: the
 * export then stops rather than mask nothing.
 */
suspend fun debugSecretValues(store: SecretStore, config: AppConfig?, registry: ProviderRegistry): List<String> =
    DebugBundle.secretValues(store, DebugBundle.secretKeys(config, registry.secretRefs().map(::secretKey)))
