package net.prototux.nothingeven.platform.desktop.secret

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException

/**
 * A [SecretStore] in the desktop keyring (GNOME Keyring, KWallet, KeePassXC) through the freedesktop Secret
 * Service (decision D9). One item per secret, found by the attributes [ATTR_APPLICATION] and [ATTR_KEY]; the
 * label names the key for the keyring's own UI, never the value.
 *
 * [get] returns null when the keyring cannot answer (locked and the prompt dismissed, service gone) and logs
 * why, [read] throws [SecretStoreUnavailableException] then; [put] and [delete] throw [SecretServiceException]. Values are never logged.
 */
class SecretServiceStore internal constructor(
    private val bus: SecretServiceBus,
    private val io: CoroutineContext = Dispatchers.IO,
    private val log: (String) -> Unit = {},
) : SecretStore, AutoCloseable {
    private val mutex = Mutex()

    override suspend fun get(key: String): String? = try {
        read(key)
    } catch (e: SecretStoreUnavailableException) {
        log("secret '$key': ${e.message}")
        null
    }

    override suspend fun read(key: String): String? = locked {
        try {
            val found = bus.search(attributes(key))
            val item = found.unlocked.firstOrNull() ?: found.locked.takeIf { it.isNotEmpty() }?.let { bus.unlock(it).firstOrNull() }
            if (item == null && found.locked.isNotEmpty()) throw SecretStoreUnavailableException("the keyring stayed locked")
            item?.let { bus.secret(it).decodeToString() }
        } catch (e: SecretServiceException) {
            throw SecretStoreUnavailableException("keyring unavailable: ${e.message}", e)
        }
    }

    override suspend fun put(key: String, value: String) = locked {
        bus.store("$LABEL_PREFIX$key", attributes(key), value.encodeToByteArray())
    }

    override suspend fun delete(key: String) = locked {
        val found = bus.search(attributes(key))
        val deletable = found.unlocked + found.locked.takeIf { it.isNotEmpty() }?.let(bus::unlock).orEmpty()
        if (deletable.size < found.unlocked.size + found.locked.size) throw SecretServiceException("secret '$key': the keyring stayed locked")
        deletable.forEach(bus::delete)
    }

    override fun close() = bus.close()

    private suspend fun <T> locked(block: () -> T): T = mutex.withLock { withContext(io) { block() } }

    private fun attributes(key: String) = mapOf(ATTR_SCHEMA to SCHEMA, ATTR_APPLICATION to APPLICATION, ATTR_KEY to key)

    companion object {
        /** libsecret's schema attribute, so tools like seahorse group the items. */
        const val ATTR_SCHEMA = "xdg:schema"
        const val SCHEMA = "net.prototux.nothingeven.Secret"
        const val ATTR_APPLICATION = "application"
        const val APPLICATION = "net.prototux.nothingeven"
        const val ATTR_KEY = "key"
        const val LABEL_PREFIX = "NothingEven: "
    }
}
