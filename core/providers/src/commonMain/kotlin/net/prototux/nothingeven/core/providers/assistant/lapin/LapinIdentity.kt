package net.prototux.nothingeven.core.providers.assistant.lapin

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.data.SecretStore
import kotlin.uuid.Uuid

/** The device id and pairing token lapin knows us by. [toString] never shows the token. */
class LapinIdentity(val deviceId: String, val token: String) {
    override fun toString(): String = "LapinIdentity($deviceId)"
}

/**
 * Keeps the identity in the [SecretStore] (D9), generated once: lapin refuses a device whose token differs from
 * the one it stored, so a lost token means approving the device again. Ported from evenapp v1
 * `lapin/client.py` `device_identity`, which kept it in `lapin.json`.
 */
class LapinIdentityStore(private val secrets: SecretStore) {
    private val lock = Mutex()

    /** Throws when the store cannot be read or written (a locked keyring). */
    suspend fun load(): LapinIdentity = lock.withLock {
        val id = secrets.get(DEVICE_ID)
        val token = secrets.get(TOKEN)
        if (!id.isNullOrBlank() && !token.isNullOrBlank()) return@withLock LapinIdentity(id, token)
        // Uuid.random() draws from the platform's secure random generator.
        val fresh = LapinIdentity(
            deviceId = id?.takeIf { it.isNotBlank() } ?: ("glasses-" + Uuid.random().toHexString()),
            token = Uuid.random().toHexString() + Uuid.random().toHexString(),
        )
        secrets.put(DEVICE_ID, fresh.deviceId)
        secrets.put(TOKEN, fresh.token)
        fresh
    }

    companion object {
        /** To be listed in `SecretKeys` (:core:data). */
        const val DEVICE_ID = "lapin.device_id"
        const val TOKEN = "lapin.token"
    }
}
