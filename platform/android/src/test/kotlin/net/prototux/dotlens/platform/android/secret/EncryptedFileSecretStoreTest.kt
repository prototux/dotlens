package net.prototux.nothingeven.platform.android.secret

import kotlinx.coroutines.runBlocking
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException
import java.io.File
import java.nio.file.Files
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Keystore is Android-only; the same code runs here with a software AES key. */
class EncryptedFileSecretStoreTest {
    private val dir: File = Files.createTempDirectory("secrets").toFile()
    private val key = aesKey()

    private fun aesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun store(k: SecretKey = key) = EncryptedFileSecretStore(dir, { k }, io = EmptyCoroutineContext)

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun putGetOverwriteDelete() = runBlocking<Unit> {
        val s = store()
        assertNull(s.get("lapin.token"))
        s.put("lapin.token", "tok-1 ünïcode")
        assertEquals("tok-1 ünïcode", s.get("lapin.token"))
        s.put("lapin.token", "tok-2")
        assertEquals("tok-2", s.get("lapin.token"))
        assertEquals("tok-2", store().get("lapin.token"), "persisted, not cached")
        s.delete("lapin.token")
        assertNull(s.get("lapin.token"))
        s.delete("lapin.token")
    }

    @Test
    fun filesRevealNeitherNameNorValue() = runBlocking<Unit> {
        store().put("openai.api_key", "sk-very-secret")
        val files = dir.listFiles().orEmpty()
        assertEquals(1, files.size, "no temp file left behind")
        assertFalse("openai" in files.single().name)
        assertFalse("sk-very-secret" in String(files.single().readBytes(), Charsets.ISO_8859_1))
    }

    @Test
    fun aSecretMovedToAnotherNameDoesNotDecrypt() = runBlocking<Unit> {
        val s = store()
        s.put("a", "alpha")
        s.put("b", "beta")
        fileFor("a").copyTo(fileFor("b"), overwrite = true)
        assertNull(s.get("b"), "the name is authenticated")
        assertEquals("alpha", s.get("a"))
    }

    @Test
    fun anotherKeyOrACorruptFileReadsAsAbsent() = runBlocking<Unit> {
        store().put("k", "v")
        assertNull(store(aesKey()).get("k"), "key reset or restore onto another phone")
        val f = dir.listFiles()!!.single()
        f.writeBytes(f.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        assertNull(store().get("k"))
        f.writeBytes(byteArrayOf(9))
        assertNull(store().get("k"))
        store().put("k", "v2")
        assertEquals("v2", store().get("k"), "put replaces an unreadable secret")
    }

    @Test
    fun aKeystoreFailureIsUnavailableNotAbsent() = runBlocking<Unit> {
        store().put("k", "v")
        assertNull(store(aesKey()).read("k"), "a lost key is a lost secret: absent")
        assertNull(store().read("missing"))
        val broken = EncryptedFileSecretStore(dir, { throw ProviderException("keystore busy") }, io = EmptyCoroutineContext)
        assertFailsWith<SecretStoreUnavailableException> { broken.read("k") }
        assertNull(broken.get("k"))
        assertEquals("v", store().read("k"))
    }

    private fun fileFor(name: String): File {
        val hex = java.security.MessageDigest.getInstance("SHA-256").digest(name.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$hex.secret")
    }
}
