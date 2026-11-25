package net.prototux.dotlens.platform.desktop.metrics

import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readLines
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalPathApi::class)
class LinkMetricsFileTest {
    private val dir: Path = createTempDirectory("dotlens-metrics")

    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    private fun line(i: Int) = """{"v":1,"metric":"BadTick","consecutive":${i.toString().padStart(4, '0')}}"""

    private suspend fun exported(file: LinkMetricsFile): List<String> =
        ByteArrayOutputStream().also { file.exportTo(it) }.toString(Charsets.UTF_8).lines().filter { it.isNotEmpty() }

    @Test
    fun linesRollUnderTheCapAndTheNewestSurvive() = runTest {
        val size = line(0).length + 1L
        val file = LinkMetricsFile(dir, capBytes = size * 20)
        for (i in 0 until 100) file.append(listOf(line(i)))
        assertTrue(file.size() <= size * 20, "${file.size()} B kept")
        val kept = exported(file)
        assertEquals(line(99), kept.last())
        assertEquals((100 - kept.size until 100).map { line(it) }, kept, "oldest first, no gaps, no duplicates")
        assertTrue(kept.size >= 10, "at least half the cap is always kept")
    }

    @Test
    fun aBatchIsWrittenTogetherAndClearRemovesEverything() = runTest {
        val file = LinkMetricsFile(dir)
        file.append(listOf(line(1), line(2)))
        file.append(emptyList())
        assertEquals(listOf(line(1), line(2)), exported(file))
        file.clear()
        assertEquals(0L, file.size())
        assertEquals(emptyList(), exported(file))
    }

    @Test
    fun theExportReplacesItsTargetWhole() = runTest {
        val file = LinkMetricsFile(dir.resolve("kept"))
        file.append(listOf(line(1), line(2)))
        val target = dir.resolve("exports/metrics.jsonl")
        assertEquals(2L * (line(1).length + 1), file.exportTo(target))
        assertEquals(listOf(line(1), line(2)), target.readLines())
        file.append(listOf(line(3)))
        file.exportTo(target)
        assertEquals(listOf(line(1), line(2), line(3)), target.readLines())
        assertEquals(listOf("metrics.jsonl"), target.parent.listDirectoryEntries().map { it.fileName.toString() }, "no temporary file left")
    }

    @Test
    fun aWriteFailureIsLoggedNotThrown() = runTest {
        val blocked = dir.resolve("not-a-dir").also { it.writeText("x") }
        val logs = mutableListOf<String>()
        val file = LinkMetricsFile(blocked, log = { logs += it })
        file.append(listOf(line(1)))
        assertTrue(logs.single().contains("1 lines dropped"), "$logs")
        assertTrue(Files.isRegularFile(blocked))
    }
}
