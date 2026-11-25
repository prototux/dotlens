package net.prototux.dotlens.platform.desktop.secret

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.prototux.dotlens.core.data.SecretStore
import net.prototux.dotlens.core.data.SecretStoreUnavailableException

/**
 * A [SecretStore] in the desktop keyring (GNOME Keyring, KWallet, KeePassXC) through the freedesktop Secret
 * Service (decision D9). One item per secret, found by the attributes [ATTR_APPLICATION] and [ATTR_KEY]; the
 * label names the key for the keyring's own UI, never the value.
 *
 * Items saved under the retired codename's attributes ([LEGACY_APPLICATION], D59) are moved to the current ones
 * the first time their key is read, so a rename keeps the user's keys.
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
            readItem(attributes(key)) ?: migrateLegacy(key)
        } catch (e: SecretServiceException) {
            throw SecretStoreUnavailableException("keyring unavailable: ${e.message}", e)
        }
    }

    private fun readItem(attributes: Map<String, String>): String? {
        val found = bus.search(attributes)
        val item = found.unlocked.firstOrNull() ?: found.locked.takeIf { it.isNotEmpty() }?.let { bus.unlock(it).firstOrNull() }
        if (item == null && found.locked.isNotEmpty()) throw SecretStoreUnavailableException("the keyring stayed locked")
        return item?.let { bus.secret(it).decodeToString() }
    }

    /** Moves [key]'s item saved under the codename's attributes, if any, to the current attributes (D59). */
    private fun migrateLegacy(key: String): String? {
        val value = readItem(legacyAttributes(key)) ?: return null
        bus.store("$LABEL_PREFIX$key", attributes(key), value.encodeToByteArray())
        bus.search(legacyAttributes(key)).unlocked.forEach(bus::delete)
        log("secret '$key': moved from the codename's keyring entry")
        return value
    }

    override suspend fun put(key: String, value: String) = locked {
        bus.store("$LABEL_PREFIX$key", attributes(key), value.encodeToByteArray())
    }

    override suspend fun delete(key: String) = locked {
        deleteItems(attributes(key))
        deleteItems(legacyAttributes(key))
    }

    private fun deleteItems(attributes: Map<String, String>) {
        val found = bus.search(attributes)
        val deletable = found.unlocked + found.locked.takeIf { it.isNotEmpty() }?.let(bus::unlock).orEmpty()
        if (deletable.size < found.unlocked.size + found.locked.size) throw SecretServiceException("secret '${attributes[ATTR_KEY]}': the keyring stayed locked")
        deletable.forEach(bus::delete)
    }

    override fun close() = bus.close()

    private suspend fun <T> locked(block: () -> T): T = mutex.withLock { withContext(io) { block() } }

    private fun attributes(key: String) = mapOf(ATTR_SCHEMA to SCHEMA, ATTR_APPLICATION to APPLICATION, ATTR_KEY to key)

    private fun legacyAttributes(key: String) = mapOf(ATTR_APPLICATION to LEGACY_APPLICATION, ATTR_KEY to key)

    companion object {
        /** libsecret's schema attribute, so tools like seahorse group the items. */
        const val ATTR_SCHEMA = "xdg:schema"
        const val SCHEMA = "net.prototux.dotlens.Secret"
        const val ATTR_APPLICATION = "application"
        const val APPLICATION = "net.prototux.dotlens"
        const val ATTR_KEY = "key"
        const val LABEL_PREFIX = "DotLens: "

        /** The application attribute of items saved before the rename to DotLens (D59), read once to move them. */
        const val LEGACY_APPLICATION = "net.prototux.nothingeven"
    }
}
