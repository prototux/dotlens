package net.prototux.nothingeven.core.features.plugins

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A plugin's own small key-value store (high scores, last choices); it never sees another plugin's keys. */
interface PluginStorage {
    suspend fun get(key: String): String?

    suspend fun put(key: String, value: String)

    suspend fun remove(key: String)
}

/**
 * Where every plugin's storage lives, by plugin id. Only an in-memory store exists so far: lasting storage needs a
 * home in the database or config, which is the architect's call (data model).
 */
interface PluginStore {
    suspend fun get(plugin: String, key: String): String?

    suspend fun put(plugin: String, key: String, value: String)

    suspend fun remove(plugin: String, key: String)

    /** [plugin]'s view of this store. */
    fun scoped(plugin: String): PluginStorage = object : PluginStorage {
        override suspend fun get(key: String) = this@PluginStore.get(plugin, key)

        override suspend fun put(key: String, value: String) = this@PluginStore.put(plugin, key, value)

        override suspend fun remove(key: String) = this@PluginStore.remove(plugin, key)
    }
}

/** Kept for as long as the app runs. */
class MemoryPluginStore : PluginStore {
    private val lock = Mutex()
    private val values = mutableMapOf<Pair<String, String>, String>()

    override suspend fun get(plugin: String, key: String): String? = lock.withLock { values[plugin to key] }

    override suspend fun put(plugin: String, key: String, value: String) = lock.withLock { values[plugin to key] = value }

    override suspend fun remove(plugin: String, key: String) {
        lock.withLock { values.remove(plugin to key) }
    }
}
