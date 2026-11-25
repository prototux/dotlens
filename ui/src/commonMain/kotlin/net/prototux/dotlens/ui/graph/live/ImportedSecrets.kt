package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CancellationException
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.providers.ProviderInstances
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef

/**
 * D53 (I104): a config import that changes a provider's server host deletes that provider's stored secrets, so a
 * crafted file cannot redirect a key or password stored on this device to a host of its choosing. Secrets are kept
 * per provider (some per section: `llm.api_key` serves every LLM provider), not per URL.
 */
object ImportedSecrets {
    /**
     * The providers [after] sends to a host [before] did not: a host added or replaced, or every URL emptied (the
     * provider then falls back to its default host). A host only dropped (one feed fewer) sends nothing elsewhere.
     */
    fun repointed(before: AppConfig, after: AppConfig): Set<ProviderRef> {
        val was = before.providerSettings().values
        val now = after.providerSettings().values
        return (was.keys + now.keys).filterTo(mutableSetOf()) { ref ->
            val old = hosts(was[ref])
            val new = hosts(now[ref])
            (new - old).isNotEmpty() || (new.isEmpty() && old.isNotEmpty())
        }
    }

    /** The secret-store keys of [providers]' secret fields, as the Providers screen stores them ([secretKey]). */
    fun keys(registry: ProviderRegistry, providers: Set<ProviderRef>): Set<String> = providers.flatMapTo(mutableSetOf()) { ref ->
        val factory = registry.factories.firstOrNull { it.kind.name == ref.kind && it.id == ProviderInstances.factoryId(ref.id) }
        factory?.schema?.fields.orEmpty().filter { it.type == SettingType.Secret }.map { secretKey(SecretRef(ref, it.key)) }
    }

    /**
     * Deletes the stored secrets of the providers the import repointed; returns the keys that held a value and were
     * deleted (names only, never values), and the ones the store refused, for the import's message.
     */
    suspend fun drop(store: SecretStore, registry: ProviderRegistry, before: AppConfig, after: AppConfig): Dropped {
        val deleted = mutableListOf<String>()
        val refused = mutableListOf<String>()
        for (key in keys(registry, repointed(before, after)).sorted()) {
            try {
                if (store.read(key) == null) continue
                store.delete(key)
                deleted += key
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                refused += key
            }
        }
        return Dropped(deleted, refused)
    }

    data class Dropped(val deleted: List<String>, val refused: List<String>) {
        /** One sentence for the import's notice; empty when nothing was stored for those providers. */
        fun text(): String = buildString {
            if (deleted.isNotEmpty()) {
                append("The file points ${deleted.joinToString()} at another server, so they were deleted from this device; enter them again in Providers. ")
            }
            if (refused.isNotEmpty()) {
                append("Could not delete ${refused.joinToString()} although their server changed: remove them in Providers before using them. ")
            }
        }.trim()
    }

    private fun hosts(values: Map<String, SettingValue>?): Set<String> = values.orEmpty().values.flatMap { v ->
        when (v) {
            is SettingValue.Text -> listOf(v.value)
            is SettingValue.TextList -> v.values
            is SettingValue.Pairs -> v.values.map { it.second }
            else -> emptyList()
        }
    }.mapNotNullTo(mutableSetOf(), ::hostOf)

    /** The lower-case host of any `scheme://host...` value; null for a value that is not a URL. */
    private fun hostOf(text: String): String? {
        val t = text.trim()
        val scheme = t.substringBefore("://", "")
        if (scheme.isEmpty() || scheme.any { !it.isLetter() }) return null
        val authority = t.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        val host = if (authority.startsWith('[')) authority.substringBefore(']').removePrefix("[") else authority.substringBefore(':')
        return host.lowercase().trimEnd('.').takeIf { it.isNotEmpty() }
    }
}
