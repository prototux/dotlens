package net.prototux.dotlens.core.data.firmware

import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.writeBytes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class FileFirmwarePackagesTest {
    private val dir: Path = createTempDirectory("dotlens-fw")
    private var now = Instant.parse("2026-11-22T10:00:00Z")
    private val clock = object : Clock {
        override fun now(): Instant = now
    }
    private val packages = FileFirmwarePackages(dir.resolve("firmware"), clock)

    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    @Test
    fun anImportIsStoredUnderItsHashAndReadBackWithDigests() = runTest {
        val bytes = ByteArray(1000) { it.toByte() }
        val stored = packages.add("g2.bin", bytes)
        assertEquals(FirmwareFiles.sha256(bytes), stored.id)
        assertEquals(64, stored.id.length)
        val file = assertNotNull(packages.read(stored.id))
        assertContentEquals(bytes, file.bytes)
        assertEquals("g2.bin", file.name)
        assertEquals(java.util.zip.CRC32().apply { update(bytes) }.value, file.crc32)
        assertNull(file.zipEntries)
    }

    @Test
    fun theSameBytesTwiceAreOnePackageAndTheListIsNewestFirst() = runTest {
        val a = packages.add("a.bin", byteArrayOf(1))
        now = Instant.parse("2026-11-22T11:00:00Z")
        val b = packages.add("b.bin", byteArrayOf(2))
        assertEquals(a, packages.add("again.bin", byteArrayOf(1)))
        assertEquals(listOf(b, a), packages.list())
        packages.delete(a.id)
        assertEquals(listOf(b), packages.list())
        assertNull(packages.read(a.id))
    }

    @Test
    fun aZipIsReadIntoItsEntries() = runTest {
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("manifest.json")); z.write("{}".encodeToByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("dir/")); z.closeEntry()
                z.putNextEntry(ZipEntry("app.bin")); z.write(ByteArray(10) { 9 }); z.closeEntry()
            }
        }.toByteArray()
        val file = assertNotNull(packages.read(packages.add("r1.zip", zip).id))
        val entries = assertNotNull(file.zipEntries)
        assertEquals(listOf("manifest.json", "app.bin"), entries.keys.toList())
        assertContentEquals(ByteArray(10) { 9 }, entries["app.bin"])
    }

    @Test
    fun aFileChangedOnDiskIsRefused() = runTest {
        val stored = packages.add("g2.bin", ByteArray(100) { 1 })
        dir.resolve("firmware").resolve("${stored.id}.pkg").writeBytes(ByteArray(100) { 2 })
        assertFailsWith<FirmwareImportException> { packages.read(stored.id) }
    }

    @Test
    fun emptyOversizedAndBadIdsAreRefused() = runTest {
        assertFailsWith<FirmwareImportException> { packages.add("empty.bin", ByteArray(0)) }
        assertFailsWith<FirmwareImportException> { packages.add("big.bin", ByteArray(FirmwareFiles.MAX_SIZE + 1)) }
        assertNull(packages.read("../../etc/passwd"))
        assertEquals(emptyList(), packages.list())
        val path = dir.resolve("plain.bin").also { Files.write(it, byteArrayOf(5, 6)) }
        assertEquals("plain.bin", packages.addFile(path).name)
    }
}
