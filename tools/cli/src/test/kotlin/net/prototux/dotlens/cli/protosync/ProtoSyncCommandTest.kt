package net.prototux.dotlens.cli.protosync

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class ProtoSyncCommandTest {
    private val root: Path = createTempDirectory("dotlens-proto-sync")
    private val repo: Path = root.resolve("repo").also {
        it.resolve("tools/re").createDirectories()
        it.resolve("tools/re/delta_report.py").writeText("")
        it.resolve("proto/g2").createDirectories()
    }

    /** Records each command and answers with the next exit status (0 when none is left). */
    private class FakeRunner(vararg codes: Int) : Runner {
        val commands = mutableListOf<List<String>>()
        private val codes = codes.toMutableList()
        override fun run(command: List<String>, dir: Path): Int {
            commands += command
            return codes.removeFirstOrNull() ?: 0
        }
    }

    @AfterTest
    fun cleanUp() = root.deleteRecursively()

    private fun xapk(manifest: String?): Path {
        val file = root.resolve("app.xapk")
        ZipOutputStream(Files.newOutputStream(file)).use { zip ->
            manifest?.let {
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(it.toByteArray())
            }
            zip.putNextEntry(ZipEntry("config.arm64_v8a.apk"))
        }
        return file
    }

    private fun run(args: ProtoSyncArgs, runner: Runner, cwd: Path = repo.resolve("tools")) =
        ProtoSyncCommand(args, runner, cwd).run()

    @Test
    fun anXapkIsExtractedThenReportedWithItsManifestVersion() {
        val app = xapk("""{"package_name":"com.even.sg","version_name":"2.5.0"}""")
        val runner = FakeRunner(0, 1)
        assertEquals(1, run(ProtoSyncArgs(app), runner))
        assertEquals(
            listOf(
                listOf("bash", "$repo/tools/re/extract_new.sh", "2.5.0", app.toString()),
                listOf("python3", "$repo/tools/re/delta_report.py", "$repo/tools/re/snapshots/2.5.0", "--version", "2.5.0"),
            ),
            runner.commands,
        )
    }

    @Test
    fun aSnapshotDirectoryIsOnlyReported() {
        val snap = repo.resolve("tools/re/snapshots/2.4.1").createDirectories()
        val runner = FakeRunner(0)
        assertEquals(0, run(ProtoSyncArgs(snap, previous = "none"), runner))
        assertEquals(
            listOf(listOf("python3", "$repo/tools/re/delta_report.py", snap.toString(), "--previous", "none")),
            runner.commands,
        )
    }

    @Test
    fun checkStopsAfterTheExtractionCheck() {
        val app = xapk("""{"version_name":"2.4.1"}""")
        val runner = FakeRunner(0)
        assertEquals(0, run(ProtoSyncArgs(app, work = root.resolve("w"), check = true), runner))
        assertEquals(
            listOf(listOf("bash", "$repo/tools/re/extract_new.sh", "--check", "2.4.1", app.toString(), "${root.resolve("w")}")),
            runner.commands,
        )
    }

    @Test
    fun aFailedExtractionSkipsTheReport() {
        val runner = FakeRunner(1)
        assertEquals(2, run(ProtoSyncArgs(xapk("""{"version_name":"2.4.1"}""")), runner))
        assertEquals(1, runner.commands.size)
    }

    @Test
    fun aPlainApkNeedsAnExplicitVersion() {
        val app = xapk(manifest = null)
        val runner = FakeRunner()
        assertEquals(2, run(ProtoSyncArgs(app), runner))
        assertTrue(runner.commands.isEmpty())
        assertEquals(0, run(ProtoSyncArgs(app, version = "2.4.1"), runner))
        assertEquals("2.4.1", runner.commands.first()[2])
    }

    @Test
    fun badInputsStopBeforeAnyTool() {
        val runner = FakeRunner()
        val notZip = root.resolve("app.apk").also { it.writeText("not a zip") }
        assertEquals(2, run(ProtoSyncArgs(notZip), runner), "not a zip")
        assertEquals(2, run(ProtoSyncArgs(root.resolve("missing.xapk")), runner), "missing file")
        assertEquals(2, run(ProtoSyncArgs(xapk("""{"version_name":"2.5.0-beta"}""")), runner), "odd version")
        assertEquals(2, run(ProtoSyncArgs(notZip, version = "2.4.1"), runner, cwd = root), "outside the checkout")
        assertEquals(2, run(ProtoSyncArgs(notZip, version = "2.4.1", repo = root), runner), "--repo not a checkout")
        assertTrue(runner.commands.isEmpty())
    }

    @Test
    fun aMissingProgramIsReportedNotThrown() {
        val runner = Runner { _, _ -> throw IOException("No such file or directory") }
        assertEquals(2, run(ProtoSyncArgs(xapk("""{"version_name":"2.4.1"}""")), runner))
    }

    @Test
    fun theCheckoutIsFoundAboveTheWorkingDirectory() {
        assertEquals(repo, AppPackage.findRepo(repo.resolve("tools/re")))
        assertNull(AppPackage.findRepo(root))
    }
}
