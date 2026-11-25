package net.prototux.nothingeven.core.data.debug

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.util.zip.ZipInputStream
import kotlin.io.path.inputStream
import kotlin.io.path.listDirectoryEntries
import kotlin.test.Test
import kotlin.test.assertEquals

class DebugZipTest {
    @Test
    fun theChosenFileHoldsEveryEntryAndNoTempFileStays() = runTest {
        val dir = Files.createTempDirectory("debug-zip")
        val target = dir.resolve("bundle.zip")
        DebugZip.save(target, listOf(DebugEntry("a.txt", "hello".encodeToByteArray()), DebugEntry("b.json", "{}".encodeToByteArray())))
        val read = ZipInputStream(target.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() }
        }
        assertEquals(mapOf("a.txt" to "hello", "b.json" to "{}"), read)
        assertEquals(listOf(target), dir.listDirectoryEntries())
    }
}
