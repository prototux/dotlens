package net.prototux.dotlens.platform.desktop.secret

import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.data.SecretStoreUnavailableException

class SecretServiceStoreTest {
    /** A keyring with one collection; [locked] items need [unlock], which [allowUnlock] grants. */
    private class FakeBus : SecretServiceBus {
        val items = mutableMapOf<String, Pair<Map<String, String>, ByteArray>>()
        val labels = mutableMapOf<String, String>()
        val locked = mutableSetOf<String>()
        var allowUnlock = true
        var down = false
        var closed = false
        private var next = 0

        override fun search(attributes: Map<String, String>): Found {
            check()
            val hits = items.filterValues { (attrs, _) -> attrs.entries.containsAll(attributes.entries) }.keys
            return Found(hits.filter { it !in locked }, hits.filter { it in locked })
        }

        override fun unlock(objects: List<String>): List<String> {
            check()
            if (!allowUnlock) return emptyList()
            locked -= objects.toSet()
            return objects
        }

        override fun secret(item: String): ByteArray {
            check()
            require(item !in locked) { "IsLocked" }
            return items.getValue(item).second
        }

        override fun store(label: String, attributes: Map<String, String>, secret: ByteArray) {
            check()
            val path = items.entries.firstOrNull { it.value.first == attributes }?.key ?: "/org/freedesktop/secrets/collection/login/${next++}"
            items[path] = attributes to secret
            labels[path] = label
        }

        override fun delete(item: String) {
            check()
            require(item !in locked) { "IsLocked" }
            items -= item
        }

        override fun close() {
            closed = true
        }

        private fun check() {
            if (down) throw SecretServiceException("org.freedesktop.DBus.Error.ServiceUnknown")
        }
    }

    private val bus = FakeBus()
    private val log = mutableListOf<String>()
    private val store = SecretServiceStore(bus, EmptyCoroutineContext, log::add)

    @Test
    fun oneItemPerKeyReplacedOnPut() = runTest {
        store.put("llm.api_key", "sk-1")
        store.put("llm.api_key", "sk-2")
        store.put("stt.api_key", "sk-3")
        assertEquals(2, bus.items.size)
        assertEquals("sk-2", store.get("llm.api_key"))
        assertNull(store.get("tts.api_key"))
        val attrs = bus.items.values.first().first
        assertEquals(SecretServiceStore.APPLICATION, attrs[SecretServiceStore.ATTR_APPLICATION])
        assertEquals("llm.api_key", attrs[SecretServiceStore.ATTR_KEY])
        assertTrue(bus.labels.values.all { it.startsWith(SecretServiceStore.LABEL_PREFIX) && "sk-" !in it })
    }

    @Test
    fun aLockedItemIsUnlockedFirstAndARefusedUnlockReadsAsAbsent() = runTest {
        store.put("llm.api_key", "sk-1")
        bus.locked += bus.items.keys
        assertEquals("sk-1", store.get("llm.api_key"))

        bus.locked += bus.items.keys
        bus.allowUnlock = false
        assertNull(store.get("llm.api_key"))
        assertFailsWith<SecretStoreUnavailableException> { store.read("llm.api_key") }
        assertNull(store.read("absent.key"), "nothing stored: certainly absent")
        assertFailsWith<SecretServiceException> { store.delete("llm.api_key") }
        assertEquals(1, bus.items.size)
        assertTrue(log.any { "locked" in it }, "$log")
    }

    @Test
    fun deleteRemovesTheItemAndAGoneServiceIsReported() = runTest {
        store.put("lapin.token", "t")
        store.delete("lapin.token")
        assertTrue(bus.items.isEmpty())

        bus.down = true
        assertNull(store.get("lapin.token"))
        assertFailsWith<SecretServiceException> { store.put("lapin.token", "t") }
        assertTrue(log.none { "\"t\"" in it || it.endsWith(": t") }, "values are never logged: $log")
        store.close()
        assertTrue(bus.closed)
    }

    @Test
    fun aKeySavedUnderTheCodenameIsMovedOnFirstRead() = runTest {
        val legacy = mapOf(SecretServiceStore.ATTR_APPLICATION to SecretServiceStore.LEGACY_APPLICATION, SecretServiceStore.ATTR_KEY to "llm.api_key")
        bus.store("legacy: llm.api_key", legacy, "sk-old".encodeToByteArray())

        assertEquals("sk-old", store.get("llm.api_key"))
        val attrs = bus.items.values.single().first
        assertEquals(SecretServiceStore.APPLICATION, attrs[SecretServiceStore.ATTR_APPLICATION])
        assertEquals("sk-old", store.get("llm.api_key"))
        assertTrue(log.single().contains("moved"), "$log")

        bus.store("legacy: stt.api_key", legacy + (SecretServiceStore.ATTR_KEY to "stt.api_key"), "x".encodeToByteArray())
        store.delete("stt.api_key")
        assertNull(store.get("stt.api_key"))
    }

    @Test
    fun withoutASecretServiceTheEncryptedFileIsUsed() {
        val dir = createTempDirectory("dotlens-pick")
        val messages = mutableListOf<String>()
        val picked = pickSecrets(dir, { null }, messages::add) { throw SecretServiceException("no session bus") }
        assertEquals(SecretBackend.EncryptedFile, picked.backend)
        assertIs<PassphraseFileSecretStore>(picked.store)
        assertTrue(messages.single().contains("no session bus"))

        val keyring = pickSecrets(dir, { null }, messages::add) { FakeBus() }
        assertEquals(SecretBackend.SecretService, keyring.backend)
        dir.toFile().deleteRecursively()
    }
}
