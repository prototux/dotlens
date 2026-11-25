package net.prototux.nothingeven.core.features

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/**
 * One client kept for the config it was made from ([K]): the same config gets the same client, another config a
 * new one (the old one is closed). Safe to call from several coroutines at once (the graph's sessions and the
 * UI): without the lock two callers could each make a client and one would never be closed. After [close],
 * [get] makes nothing.
 */
internal class CachedClient<K, V : AutoCloseable> : AutoCloseable {
    private val lock = Mutex()

    @Volatile
    private var current: Pair<K, V>? = null

    @Volatile
    private var closed = false

    suspend fun get(key: K, create: (K) -> V): V? = lock.withLock {
        if (closed) return null
        current?.takeIf { it.first == key }?.let { return it.second }
        val fresh = create(key)
        current?.second?.close()
        current = key to fresh
        // A close() that ran meanwhile may not have seen it.
        if (closed) {
            fresh.close()
            current = null
            return null
        }
        fresh
    }

    override fun close() {
        closed = true
        current?.second?.close()
        current = null
    }
}
