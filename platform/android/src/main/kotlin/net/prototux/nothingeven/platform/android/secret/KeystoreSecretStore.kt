package net.prototux.nothingeven.platform.android.secret

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import net.prototux.nothingeven.core.data.SecretStore
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The Android [SecretStore]: an AES-256-GCM key that never leaves the Android Keystore, ciphertext under
 * `noBackupFilesDir/secrets` (excluded from backups, which could not carry the key anyway).
 *
 * The key needs no user authentication: the foreground service reads tokens with the screen locked.
 * StrongBox is not requested because many phones lack it and key generation would fail there.
 */
fun androidSecretStore(context: Context): SecretStore {
    val keys = KeystoreKey(KEY_ALIAS)
    return EncryptedFileSecretStore(
        dir = File(context.noBackupFilesDir, "secrets"),
        key = keys::get,
        log = { Log.w("NothingEven.secrets", it) },
    )
}

/** Versioned so a future key policy can live next to this one. */
private const val KEY_ALIAS = "nothingeven.secretstore.v1"

/** Loads the Keystore key, creating it on first use; cached after the first success. */
private class KeystoreKey(private val alias: String) {
    @Volatile private var cached: SecretKey? = null

    @Synchronized
    fun get(): SecretKey = cached ?: (load() ?: create()).also { cached = it }

    private fun load(): SecretKey? {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        return store.getKey(alias, null) as? SecretKey
    }

    private fun create(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
    }
}
