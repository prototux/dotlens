package net.prototux.nothingeven.core.features

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CachedClientTest {
    private class Client(val key: String) : AutoCloseable {
        var closed = false

        override fun close() {
            closed = true
        }
    }

    @Test
    fun callersOnSeveralThreadsShareOneClientPerConfig() = runTest {
        val cache = CachedClient<String, Client>()
        // Only touched inside the cache's lock, so a missing lock shows as a second client (or a broken list).
        val made = mutableListOf<Client>()
        val got = withContext(Dispatchers.Default) {
            (1..64).map { async { cache.get("a") { k -> Client(k).also { made += it } } } }.awaitAll()
        }
        assertEquals(1, made.size, "one client made")
        assertTrue(got.all { it === made.single() })
        assertTrue(!made.single().closed)
    }

    @Test
    fun anotherConfigClosesTheOldClientAndCloseEndsIt() = runTest {
        val cache = CachedClient<String, Client>()
        val a = cache.get("a") { Client(it) }!!
        assertSame(a, cache.get("a") { error("not rebuilt") })
        val b = cache.get("b") { Client(it) }!!
        assertTrue(a.closed && !b.closed)
        cache.close()
        assertTrue(b.closed)
        assertNull(cache.get("b") { Client(it) }, "nothing is made after close")
    }
}
