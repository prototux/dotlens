package net.prototux.nothingeven.core.providers

import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.core.providers.settings.SettingError
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

/**
 * Makes one implementation of a provider SPI (PLAN §2.1). [config] turns values that passed [schema] into the
 * typed config [C]; [create] builds the provider. [evenCloud] marks implementations that talk to Even's
 * servers: the registry hides them while the Even-cloud switch is off (PLAN §2.4, D8).
 */
interface ProviderFactory<C, P : Provider> {
    val kind: ProviderKind<P>

    /** Stable id, used as the config table name (`[providers.weather.open_meteo]`). */
    val id: String
    val evenCloud: Boolean
    val schema: SettingsSchema

    fun config(values: SettingValues): C
    fun create(cfg: C, http: HttpFactory): P

    fun build(raw: Map<String, SettingValue>, http: HttpFactory): BuildResult<P> =
        when (val r = schema.resolve(raw)) {
            is SchemaResult.Invalid -> BuildResult.Invalid(r.errors)
            is SchemaResult.Valid -> BuildResult.Built(create(config(r.values), http))
        }
}

sealed interface BuildResult<out P : Provider> {
    data class Built<P : Provider>(val provider: P) : BuildResult<P>
    data class Invalid(val errors: List<SettingError>) : BuildResult<Nothing>
}

/** The provider implementations compiled into the app; the UI lists them, the app graph builds from them. */
class ProviderRegistry(val factories: List<ProviderFactory<*, *>>) {
    init {
        val keys = factories.map { it.kind to it.id }
        require(keys.toSet().size == keys.size) { "duplicate provider ids: $keys" }
    }

    /** Factories of [kind] the user may pick; Even-cloud ones only while [evenCloudEnabled]. */
    fun available(kind: ProviderKind<*>, evenCloudEnabled: Boolean): List<ProviderFactory<*, *>> =
        factories.filter { it.kind === kind && (evenCloudEnabled || !it.evenCloud) }

    fun find(kind: ProviderKind<*>, id: String, evenCloudEnabled: Boolean): ProviderFactory<*, *>? =
        available(kind, evenCloudEnabled).firstOrNull { it.id == id }
}

/** The configured provider instances, by kind, in the user's order. */
interface Providers {
    fun <P : Provider> all(kind: ProviderKind<P>): List<P>

    fun <P : Provider> first(kind: ProviderKind<P>): P? = all(kind).firstOrNull()
}

class ProviderSet private constructor(private val byKind: Map<ProviderKind<*>, List<Provider>>) : Providers {
    @Suppress("UNCHECKED_CAST") // add() only stores a P under ProviderKind<P>.
    override fun <P : Provider> all(kind: ProviderKind<P>): List<P> = byKind[kind].orEmpty() as List<P>

    class Builder {
        private val byKind = mutableMapOf<ProviderKind<*>, MutableList<Provider>>()

        fun <P : Provider> add(kind: ProviderKind<P>, provider: P): Builder = apply {
            byKind.getOrPut(kind) { mutableListOf() } += provider
        }

        fun build(): ProviderSet = ProviderSet(byKind.mapValues { it.value.toList() })
    }

    companion object {
        val Empty: ProviderSet = Builder().build()
    }
}
