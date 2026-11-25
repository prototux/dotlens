package net.prototux.nothingeven.platform.android.secret

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.CoroutineContext

/**
 * A [SecretStore] of one AES-GCM file per secret under [dir]. The file name is the SHA-256 of the secret's
 * name (names are not exposed), the name is the GCM associated data (a file renamed to another secret's name
 * fails to decrypt), and a write goes to a temp file renamed over the old one (no torn secret).
 *
 * File format, version 1: `[0x01][IV length][IV][ciphertext + 16-byte tag]`.
 *
 * [key] supplies the AES key; on Android it lives in the Keystore ([androidSecretStore]), in tests it is a
 * software key. A secret that no longer decrypts (key reset, restore onto another device, corrupt file)
 * reads as absent and is logged; [put] replaces it.
 */
class EncryptedFileSecretStore(
    private val dir: File,
    private val key: () -> SecretKey,
    private val io: CoroutineContext = Dispatchers.IO,
    private val log: (String) -> Unit = {},
) : SecretStore {
    private val mutex = Mutex()

    override suspend fun get(k: String): String? = try {
        read(k)
    } catch (e: SecretStoreUnavailableException) {
        log("secret '$k': ${e.message}")
        null
    }

    /**
     * A secret that fails its GCM check or has a bad format is lost for good (see the class doc), so it reads as
     * absent; any other I/O, crypto or Keystore error may pass, so it throws [SecretStoreUnavailableException].
     */
    override suspend fun read(k: String): String? = locked {
        val file = fileOf(k)
        if (!file.exists()) return@locked null
        try {
            decrypt(k, file.readBytes())
        } catch (e: IOException) {
            throw SecretStoreUnavailableException("unreadable: $e", e)
        } catch (e: AEADBadTagException) {
            log("secret '$k' does not decrypt: $e")
            null
        } catch (e: CorruptSecretException) {
            log("secret '$k' does not decrypt: $e")
            null
        } catch (e: GeneralSecurityException) {
            throw SecretStoreUnavailableException("crypto error: $e", e)
        } catch (e: ProviderException) {
            // Android Keystore reports a missing or invalidated key this way.
            throw SecretStoreUnavailableException("keystore error: $e", e)
        }
    }

    /** Throws [IOException] or [GeneralSecurityException] when the secret could not be saved. */
    override suspend fun put(k: String, v: String) = locked {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create $dir")
        val file = fileOf(k)
        val tmp = File(dir, "${file.name}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(encrypt(k, v))
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("cannot replace $file")
        }
    }

    override suspend fun delete(k: String) = locked {
        val file = fileOf(k)
        if (file.exists() && !file.delete()) throw IOException("cannot delete $file")
    }

    private suspend fun <T> locked(block: () -> T): T = mutex.withLock { withContext(io) { block() } }

    private fun fileOf(k: String): File = File(dir, sha256Hex(k) + SUFFIX)

    private fun encrypt(name: String, value: String): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // No IV passed: the provider picks a random one (the Android Keystore insists on doing so).
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(name.encodeToByteArray())
        val iv = cipher.iv
        val sealed = cipher.doFinal(value.encodeToByteArray())
        return byteArrayOf(VERSION, iv.size.toByte()) + iv + sealed
    }

    private fun decrypt(name: String, bytes: ByteArray): String {
        if (bytes.size < 2 || bytes[0] != VERSION) throw CorruptSecretException("unknown secret file format")
        val ivLength = bytes[1].toInt() and 0xFF
        if (bytes.size < 2 + ivLength + TAG_BITS / 8) throw CorruptSecretException("secret file truncated")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 2, ivLength))
        cipher.updateAAD(name.encodeToByteArray())
        return cipher.doFinal(bytes, 2 + ivLength, bytes.size - 2 - ivLength).decodeToString()
    }

    private class CorruptSecretException(message: String) : GeneralSecurityException(message)

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val VERSION: Byte = 1
        const val SUFFIX = ".secret"

        fun sha256Hex(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.encodeToByteArray()).joinToString("") { "%02x".format(it) }
    }
}
