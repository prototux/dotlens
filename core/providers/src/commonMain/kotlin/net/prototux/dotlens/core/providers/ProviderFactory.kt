package net.prototux.dotlens.core.providers

import net.prototux.dotlens.core.net.HttpFactory
import net.prototux.dotlens.core.providers.settings.SchemaResult
import net.prototux.dotlens.core.providers.settings.SettingError
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.settings.SettingValues
import net.prototux.dotlens.core.providers.settings.SettingsSchema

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
        require(factories.none { '-' in it.id }) { "a factory id may not contain '-' (instance ids use it)" }
    }

    /** Factories of [kind] the user may pick; Even-cloud ones only while [evenCloudEnabled]. */
    fun available(kind: ProviderKind<*>, evenCloudEnabled: Boolean): List<ProviderFactory<*, *>> =
        factories.filter { it.kind === kind && (evenCloudEnabled || !it.evenCloud) }

    /** The factory of [id], a factory id or an instance id ([ProviderInstances]: `caldav-2` is made by `caldav`). */
    fun find(kind: ProviderKind<*>, id: String, evenCloudEnabled: Boolean): ProviderFactory<*, *>? =
        available(kind, evenCloudEnabled).firstOrNull { it.id == ProviderInstances.factoryId(id) }
}

/**
 * Several configured providers of one kind made by one factory (CalDAV accounts, D44): the first has the factory's
 * id (`caldav`), the others the factory id and a number (`caldav-2`, `caldav-3`). Factory ids never contain `-`,
 * and `-` is allowed in config.toml's provider ids, so the scheme needs no new key. Each instance has its own
 * values and secrets under its id.
 */
object ProviderInstances {
    private const val SEPARATOR = '-'

    fun factoryId(instanceId: String): String = instanceId.substringBefore(SEPARATOR)

    /** Instance [n] (from 1) of [factoryId]. */
    fun instanceId(factoryId: String, n: Int): String {
        require(n >= 1) { "instances count from 1" }
        return if (n == 1) factoryId else "$factoryId$SEPARATOR$n"
    }

    /** The first instance id of [factoryId] not in [taken]. */
    fun next(factoryId: String, taken: Collection<String>): String =
        generateSequence(1) { it + 1 }.map { instanceId(factoryId, it) }.first { it !in taken }
}

/**
 * The configured provider instances, by kind, in the user's order. Asked at the time of use, not kept: the settings may
 * have changed since. Suspending, since a provider's stored key or login is read when it is built.
 */
interface Providers {
    suspend fun <P : Provider> all(kind: ProviderKind<P>): List<P>

    suspend fun <P : Provider> first(kind: ProviderKind<P>): P? = all(kind).firstOrNull()
}

class ProviderSet private constructor(private val byKind: Map<ProviderKind<*>, List<Provider>>) : Providers {
    @Suppress("UNCHECKED_CAST") // add() only stores a P under ProviderKind<P>.
    override suspend fun <P : Provider> all(kind: ProviderKind<P>): List<P> = byKind[kind].orEmpty() as List<P>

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
