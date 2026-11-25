package net.prototux.nothingeven.platform.desktop.secret

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.WRITE
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException

/** The passphrase was not given, or it does not open the file; nothing was read or written. */
class SecretStoreLockedException(message: String) : GeneralSecurityException(message)

/**
 * The desktop fallback when no Secret Service runs (decision D9): every secret in one file, AES-256-GCM under a
 * key derived from the user's passphrase with PBKDF2-HMAC-SHA256 (JDK only). [passphrase] is asked once, when
 * the file is first needed; the derived key then stays in memory for this run, and so does a refusal (declined or
 * wrong passphrase: the store stays locked without asking again). The passphrase array is wiped
 * after use; null means the user declined.
 *
 * File format, version 1: `"NESF" [1] [kdf 1 = PBKDF2-HMAC-SHA256] [iterations u32] [salt len][salt] [iv len][iv]
 * [ciphertext + 16-byte tag]`; everything before the ciphertext is the GCM associated data. The plaintext is
 * `[count u32]` then `[len u32][UTF-8 name][len u32][UTF-8 value]` per secret. Writes replace the file
 * atomically and owner-only, with a fresh IV each time.
 *
 * [get] returns null (logged) while locked or when the file is unreadable, [read] throws
 * [SecretStoreUnavailableException] then; [put] and [delete] throw then
 * ([SecretStoreLockedException], [IOException]), so a mistyped passphrase or a damaged file is never replaced.
 */
class PassphraseFileSecretStore(
    private val file: Path,
    private val passphrase: suspend () -> CharArray?,
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val io: CoroutineContext = Dispatchers.IO,
    private val log: (String) -> Unit = {},
) : SecretStore {
    private class Unlocked(val salt: ByteArray, val iterations: Int, val key: SecretKey)

    private val mutex = Mutex()
    private var unlocked: Unlocked? = null

    // A declined or wrong passphrase holds for the rest of the run: without it every read prompted again (P4 review).
    private var refusal: String? = null
    private val random = SecureRandom()

    override suspend fun get(key: String): String? = try {
        read(key)
    } catch (e: SecretStoreUnavailableException) {
        log("secret '$key': ${e.message}")
        null
    }

    override suspend fun read(key: String): String? = mutex.withLock {
        try {
            readAll()?.get(key)
        } catch (e: SecretStoreLockedException) {
            throw SecretStoreUnavailableException(e.message ?: "the secret file is locked", e)
        } catch (e: IOException) {
            throw SecretStoreUnavailableException("$file unreadable: ${e.message}", e)
        }
    }

    override suspend fun put(key: String, value: String) = mutex.withLock {
        write((readAll() ?: emptyMap()) + (key to value))
    }

    override suspend fun delete(key: String) = mutex.withLock {
        val secrets = readAll() ?: return@withLock
        if (key in secrets) write(secrets - key)
    }

    /** The stored secrets, or null when there is no file yet. */
    private suspend fun readAll(): Map<String, String>? {
        val bytes = withContext(io) {
            try {
                Files.readAllBytes(file)
            } catch (e: NoSuchFileException) {
                null
            }
        } ?: return null
        val sealed = Sealed.parse(bytes)
        val current = unlocked?.takeIf { it.salt.contentEquals(sealed.salt) && it.iterations == sealed.iterations }
            ?: Unlocked(sealed.salt, sealed.iterations, derive(askPassphrase(), sealed.salt, sealed.iterations))
        val plain = try {
            withContext(io) { sealed.open(current.key) }
        } catch (e: AEADBadTagException) {
            unlocked = null
            throw refused("wrong passphrase (or the file was altered)")
        }
        unlocked = current
        return decodeSecrets(plain)
    }

    private suspend fun write(secrets: Map<String, String>) {
        val current = unlocked ?: newKey()
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val header = Sealed.header(current.iterations, current.salt, iv)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, current.key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(header)
        val bytes = header + cipher.doFinal(encodeSecrets(secrets))
        withContext(io) { replace(bytes) }
        unlocked = current
    }

    /** First write: a new file, so a new salt and the passphrase that will guard it. */
    private suspend fun newKey(): Unlocked {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        return Unlocked(salt, iterations, derive(askPassphrase(), salt, iterations))
    }

    private suspend fun askPassphrase(): CharArray {
        refusal?.let { throw SecretStoreLockedException("$it; restart the app to try again") }
        return passphrase()?.takeIf { it.isNotEmpty() } ?: throw refused("the secret file is locked (no passphrase given)")
    }

    private fun refused(why: String): SecretStoreLockedException {
        refusal = why
        return SecretStoreLockedException(why)
    }

    private suspend fun derive(pass: CharArray, salt: ByteArray, rounds: Int): SecretKey = withContext(io) {
        val spec = PBEKeySpec(pass, salt, rounds, KEY_BITS)
        try {
            SecretKeySpec(SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
            pass.fill('\u0000')
        }
    }

    /** Temp file in the same directory (owner-only on POSIX), fsync, atomic rename. */
    private fun replace(bytes: ByteArray) {
        val dir = file.toAbsolutePath().parent
        Files.createDirectories(dir)
        val tmp = Files.createTempFile(dir, ".${file.fileName}.", ".tmp")
        try {
            FileChannel.open(tmp, WRITE).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
            Files.move(tmp, file, ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    /** The parsed file. Throws [IOException] for anything that is not a version-1 secret file. */
    private class Sealed(val iterations: Int, val salt: ByteArray, val iv: ByteArray, val aad: ByteArray, val body: ByteArray) {
        fun open(key: SecretKey): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad)
            return cipher.doFinal(body)
        }

        companion object {
            fun header(iterations: Int, salt: ByteArray, iv: ByteArray): ByteArray {
                val out = ByteArrayOutputStream()
                DataOutputStream(out).apply {
                    write(MAGIC)
                    writeByte(VERSION)
                    writeByte(KDF_PBKDF2_SHA256)
                    writeInt(iterations)
                    writeByte(salt.size)
                    write(salt)
                    writeByte(iv.size)
                    write(iv)
                }
                return out.toByteArray()
            }

            fun parse(bytes: ByteArray): Sealed = try {
                val input = DataInputStream(ByteArrayInputStream(bytes))
                val magic = ByteArray(MAGIC.size).also(input::readFully)
                if (!magic.contentEquals(MAGIC)) throw IOException("not a NothingEven secret file")
                val version = input.readUnsignedByte()
                val kdf = input.readUnsignedByte()
                if (version != VERSION || kdf != KDF_PBKDF2_SHA256) throw IOException("secret file version $version / kdf $kdf is not supported")
                val iterations = input.readInt()
                if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) throw IOException("secret file: $iterations PBKDF2 iterations")
                val salt = ByteArray(input.readUnsignedByte()).also(input::readFully)
                val iv = ByteArray(input.readUnsignedByte()).also(input::readFully)
                val headerSize = bytes.size - input.available()
                if (input.available() < TAG_BITS / 8) throw IOException("secret file truncated")
                Sealed(iterations, salt, iv, bytes.copyOfRange(0, headerSize), bytes.copyOfRange(headerSize, bytes.size))
            } catch (e: EOFException) {
                throw IOException("secret file truncated", e)
            }
        }
    }

    companion object {
        /** OWASP's 2023 figure for PBKDF2-HMAC-SHA256; about a second once per run on a desktop CPU. */
        const val DEFAULT_ITERATIONS = 600_000
        const val FILE_NAME = "secrets.enc"

        private val MAGIC = "NESF".encodeToByteArray()
        private const val VERSION = 1
        private const val KDF_PBKDF2_SHA256 = 1
        private const val KDF = "PBKDF2WithHmacSHA256"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val TAG_BITS = 128
        private const val SALT_BYTES = 16
        private const val IV_BYTES = 12

        /** Bounds on a file's own iteration count, so a doctored file cannot make the KDF trivial or endless. */
        private const val MIN_ITERATIONS = 1_000
        private const val MAX_ITERATIONS = 10_000_000

        private fun encodeSecrets(secrets: Map<String, String>): ByteArray {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).apply {
                writeInt(secrets.size)
                secrets.forEach { (k, v) ->
                    k.encodeToByteArray().let { writeInt(it.size); write(it) }
                    v.encodeToByteArray().let { writeInt(it.size); write(it) }
                }
            }
            return out.toByteArray()
        }

        private fun decodeSecrets(bytes: ByteArray): Map<String, String> = try {
            val input = DataInputStream(ByteArrayInputStream(bytes))
            fun text(): String {
                val size = input.readInt()
                if (size !in 0..input.available()) throw IOException("secret file: bad length $size")
                return ByteArray(size).also(input::readFully).decodeToString()
            }
            val count = input.readInt()
            if (count < 0) throw IOException("secret file: bad count $count")
            buildMap { repeat(count) { put(text(), text()) } }
        } catch (e: EOFException) {
            throw IOException("secret file truncated", e)
        }
    }
}
