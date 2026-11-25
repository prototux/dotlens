package net.prototux.nothingeven.platform.desktop.secret

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class PassphraseFileSecretStoreTest {
    private val dir: Path = createTempDirectory("ne-secrets")
    private val file = dir.resolve(PassphraseFileSecretStore.FILE_NAME)
    private var asked = 0

    private fun store(pass: String? = "correct horse") = PassphraseFileSecretStore(
        file,
        passphrase = { asked++; pass?.toCharArray() },
        iterations = 1_000,
        io = EmptyCoroutineContext,
    )

    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    @Test
    fun secretsRoundTripAcrossRunsAndThePassphraseIsAskedOncePerRun() = runTest {
        val first = store()
        assertNull(first.get("llm.api_key"), "no file yet: nothing to unlock")
        assertEquals(0, asked)
        first.put("llm.api_key", "sk-1")
        first.put("lapin.token", "tok-é")
        first.put("llm.api_key", "sk-2")
        assertEquals(1, asked)

        val second = store()
        assertEquals("sk-2", second.get("llm.api_key"))
        assertEquals("tok-é", second.get("lapin.token"))
        second.delete("lapin.token")
        assertNull(second.get("lapin.token"))
        assertEquals(2, asked)
    }

    @Test
    fun theFileHoldsNoPlaintextAndIsOwnerOnly() = runTest {
        store().put("weather.api_key", "very-secret-value")
        val bytes = file.readBytes()
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("very-secret-value"))
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("weather.api_key"), "names are encrypted too")
        val perms = Files.getPosixFilePermissions(file)
        assertEquals(setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), perms)
    }

    @Test
    fun aWrongPassphraseReadsNothingAndNeverOverwrites() = runTest {
        store().put("llm.api_key", "sk-1")
        val before = file.readBytes()
        val wrong = store(pass = "wrong")
        assertNull(wrong.get("llm.api_key"))
        assertFailsWith<SecretStoreUnavailableException> { wrong.read("llm.api_key") }
        assertFailsWith<SecretStoreLockedException> { wrong.put("x", "y") }
        assertFailsWith<SecretStoreLockedException> { wrong.delete("llm.api_key") }
        assertContentEquals(before, file.readBytes())
        assertEquals("sk-1", store().get("llm.api_key"))
    }

    @Test
    fun aDeclinedPassphraseLeavesTheStoreLocked() = runTest {
        store().put("llm.api_key", "sk-1")
        val declined = store(pass = null)
        assertNull(declined.get("llm.api_key"))
        assertFailsWith<SecretStoreUnavailableException> { declined.read("llm.api_key") }
        assertNull(PassphraseFileSecretStore(dir.resolve("none.enc"), { null }, io = EmptyCoroutineContext).read("k"), "no file: absent, no prompt")
        assertFailsWith<SecretStoreLockedException> { declined.put("x", "y") }
        assertFailsWith<SecretStoreLockedException> { store(pass = "").put("x", "y") }
    }

    @Test
    fun aRefusedPassphraseIsNotAskedAgainThisRun() = runTest {
        store().put("llm.api_key", "sk-1")
        asked = 0
        val declined = store(pass = null)
        repeat(3) { assertNull(declined.get("llm.api_key")) }
        assertFailsWith<SecretStoreLockedException> { declined.put("x", "y") }
        assertEquals(1, asked)
        val wrong = store(pass = "wrong")
        repeat(3) { assertNull(wrong.get("llm.api_key")) }
        assertEquals(2, asked)
    }

    @Test
    fun anAlteredOrForeignFileIsRefused() = runTest {
        store().put("llm.api_key", "sk-1")
        val bytes = file.readBytes()
        file.writeBytes(bytes.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
        assertNull(store().get("llm.api_key"))
        assertFailsWith<SecretStoreLockedException> { store().put("x", "y") }

        file.writeBytes(bytes.copyOf().also { it[8] = 0 }) // 1000 iterations -> 232
        assertNull(store().get("llm.api_key"), "iterations in the header are authenticated (and bounded)")

        file.writeBytes("not a secret file".encodeToByteArray())
        assertNull(store().get("llm.api_key"))
        assertFailsWith<SecretStoreUnavailableException> { store().read("llm.api_key") }
        assertFailsWith<IOException> { store().put("x", "y") }
        assertTrue(file.readBytes().decodeToString() == "not a secret file", "a foreign file is never replaced")
    }
}
