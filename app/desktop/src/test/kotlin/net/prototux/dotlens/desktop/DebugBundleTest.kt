package net.prototux.nothingeven.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.LogLine
import net.prototux.nothingeven.ui.graph.Outcome

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class DebugBundleTest {
    private val dir: Path = createTempDirectory("ne-debug")
    private val at = Instant.parse("2026-11-22T10:00:00Z")

    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    private val snapshot = DebugSnapshot(
        appVersion = "test",
        mode = BackendMode.Simulator,
        glasses = GlassesStatus(links = mapOf(Lens.Left to LinkState.Ready), firmware = mapOf(Lens.Left to "2.4.1")),
        capabilities = null,
        ring = RingStatus(link = LinkState.Idle, firmware = "1.0"),
        log = listOf(LogLine(at, "g2: connected")),
        metricCounts = mapOf("Recovery" to 1, "BadTick" to 3),
        unknownFrames = listOf(UnknownFrame(at, GlassesModel.G2, channel = 7, command = null, firmware = "a\"b", raw = byteArrayOf(0x0a, -1))),
        system = mapOf("java.version" to "21"),
    )

    @Test
    fun theBundleHoldsEveryPartAndTheMetricsFile() = runTest {
        val target = dir.resolve("debug.zip")
        val picker = FakePicker(target)
        val bundle = DebugBundle(picker, { snapshot }, { out -> out.write("{\"m\":1}\n".encodeToByteArray()) }) { LocalDate.of(2026, 11, 22) }
        assertIs<Outcome.Ok>(bundle.export())
        assertEquals(listOf("nothingeven-debug-2026-11-22.zip"), picker.suggested)
        ZipFile(target.toFile()).use { zip ->
            fun text(name: String) = zip.getInputStream(zip.getEntry(name)).readBytes().decodeToString()
            assertEquals(
                listOf(DebugBundle.README, DebugBundle.VERSIONS, DebugBundle.LOG, DebugBundle.LINK_METRICS, DebugBundle.METRIC_COUNTS, DebugBundle.UNKNOWN_FRAMES),
                zip.entries().toList().map { it.name },
            )
            assertEquals("{\"m\":1}\n", text(DebugBundle.LINK_METRICS))
            assertEquals("BadTick 3\nRecovery 1\n", text(DebugBundle.METRIC_COUNTS))
            assertEquals("2026-11-22T10:00:00Z g2: connected\n", text(DebugBundle.LOG))
            val versions = text(DebugBundle.VERSIONS)
            assertTrue("glasses.firmware.Left 2.4.1" in versions && "ring.firmware 1.0" in versions && "backend Simulator" in versions, versions)
        }
        assertEquals(listOf("debug.zip"), Files.list(dir).use { s -> s.map { it.fileName.toString() }.toList() })
    }

    @Test
    fun storedSecretsAndUrlCredentialsAreMaskedInTheLogAndMetrics() = runTest {
        val target = dir.resolve("debug.zip")
        val leaky = snapshot.copy(
            log = listOf(
                LogLine(at, "notes: CalDAV https://me:hunter22@dav.lan/notes/: 401"),
                LogLine(at, "terminal: wss://term.lan/events?token=tok-123456 closed"),
                LogLine(at, "llm: rejected key sk-live-abcdef"),
            ),
            secrets = listOf("sk-live-abcdef"),
        )
        val bundle = DebugBundle(FakePicker(target), { leaky }, { out -> out.write("{\"key\":\"sk-live-abcdef\"}\n".encodeToByteArray()) })
        assertIs<Outcome.Ok>(bundle.export())
        ZipFile(target.toFile()).use { zip ->
            val all = zip.entries().toList().joinToString("\n") { zip.getInputStream(it).readBytes().decodeToString() }
            for (leak in listOf("hunter22", "tok-123456", "sk-live-abcdef")) assertFalse(leak in all, "the bundle leaks $leak")
            assertTrue("dav.lan" in all, "the rest of the line is kept")
        }
    }

    @Test
    fun anUnreadableSecretStoreWritesNothing() = runTest {
        val target = dir.resolve("debug.zip")
        val bundle = DebugBundle(FakePicker(target), { throw SecretStoreUnavailableException("keyring locked") }, {})
        assertIs<Outcome.Failed>(bundle.export())
        assertFalse(Files.exists(target))
    }

    @Test
    fun unknownFramesUseTheJsonlLogFields() {
        assertEquals(
            "{\"at\":\"2026-11-22T10:00:00Z\",\"model\":\"G2\",\"channel\":7,\"command\":null,\"firmware\":\"a\\\"b\",\"raw\":\"0aff\"}",
            DebugBundle.unknownFrameLine(snapshot.unknownFrames.single()),
        )
    }

    @Test
    fun aClosedChooserWritesNothing() = runTest {
        val bundle = DebugBundle(FakePicker(answer = null), { snapshot }, {})
        assertEquals(DesktopConfigTransfer.CANCELLED, bundle.export())
        assertFalse(Files.list(dir).use { it.findAny().isPresent })
    }

    @Test
    fun anUnwritableTargetFailsWithoutLeavingATemporaryFile() = runTest {
        val target = dir.resolve("missing-dir").resolve("debug.zip")
        assertIs<Outcome.Failed>(DebugBundle(FakePicker(target), { snapshot }, {}).export())
        assertFalse(Files.exists(target))
    }
}
