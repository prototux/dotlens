package net.prototux.nothingeven.desktop

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException
import net.prototux.nothingeven.core.data.debug.Redaction
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.platform.desktop.ui.files.FileFilter
import net.prototux.nothingeven.platform.desktop.ui.files.FilePicker
import net.prototux.nothingeven.platform.desktop.ui.files.FilePickerException
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.LogLine
import net.prototux.nothingeven.ui.graph.Outcome

/** What the debug bundle reads, as it is at export time. */
internal data class DebugSnapshot(
    val appVersion: String,
    val mode: BackendMode,
    val glasses: GlassesStatus,
    val capabilities: Capabilities?,
    val ring: RingStatus?,
    val log: List<LogLine>,
    val metricCounts: Map<String, Int>,
    val unknownFrames: List<UnknownFrame>,
    /** The opt-in frame trace as JSON Lines; null when it was off. */
    val frameTrace: String? = null,
    /** The stored secret values ([debugSecretValues]), masked wherever they appear in the bundle. */
    val secrets: List<String> = emptyList(),
    val system: Map<String, String> = systemInfo(),
)

/**
 * The D43 "export debug bundle" on the desktop: a zip of versions, the log, the link metrics file, the metric
 * counts and the unknown frames. Every text goes through core's [Redaction] (the stored secrets by value, URL
 * credentials and tokens by shape), as on Android; no config.toml (it can hold places and hosts) and no device
 * addresses. The unknown frames can hold text shown on the glasses, which the notice says.
 */
internal class DebugBundle(
    private val picker: FilePicker,
    /** Throws [SecretStoreUnavailableException] when the secrets cannot be read: nothing is written then. */
    private val snapshot: suspend () -> DebugSnapshot,
    /** Writes the link-metrics JSONL into the stream (`LinkMetricsFile.exportTo`), not closing it. */
    private val linkMetrics: suspend (OutputStream) -> Unit,
    private val today: () -> LocalDate = LocalDate::now,
) : net.prototux.nothingeven.ui.graph.DebugBundle {
    override suspend fun export(): Outcome {
        val target = try {
            picker.saveFile("Export debug bundle", "nothingeven-debug-${today()}.zip", ZIP)
        } catch (e: FilePickerException) {
            return Outcome.Failed("Debug bundle: no file chooser (${e.message})")
        } ?: return DesktopConfigTransfer.CANCELLED
        return try {
            write(target, snapshot())
            Outcome.Ok(
                "Saved to $target: versions, log, link metrics and unknown frames. Keys, passwords and tokens are " +
                    "masked; no config or device addresses. Unknown frames can contain text that was shown on the glasses.",
            )
        } catch (e: SecretStoreUnavailableException) {
            Outcome.Failed("Debug bundle not made: the secret store cannot be read, so the secrets could not be masked (${e.message})")
        } catch (e: IOException) {
            Outcome.Failed("Debug bundle not saved: ${e.message ?: e::class.simpleName}")
        }
    }

    /** Replaces [target] atomically (a temporary file next to it, then a rename). Throws [IOException]. */
    suspend fun write(target: Path, s: DebugSnapshot): Unit = withContext(Dispatchers.IO) {
        val tmp = Files.createTempFile(target.toAbsolutePath().parent, ".${target.fileName}", ".tmp")
        try {
            val redact = Redaction(s.secrets)
            val metrics = ByteArrayOutputStream().also { linkMetrics(it) }.toByteArray().decodeToString()
            ZipOutputStream(Files.newOutputStream(tmp)).use { zip ->
                zip.text(README, readme())
                zip.text(VERSIONS, redact.text(versionsText(s)))
                zip.text(LOG, redact.text(logText(s.log)))
                zip.text(LINK_METRICS, redact.text(metrics))
                zip.text(METRIC_COUNTS, redact.text(countsText(s.metricCounts)))
                zip.text(UNKNOWN_FRAMES, redact.text(s.unknownFrames.joinToString("") { unknownFrameLine(it) + "\n" }))
                s.frameTrace?.let { zip.text(FRAME_TRACE, redact.text(it)) }
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            Unit
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    private fun ZipOutputStream.text(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.encodeToByteArray())
        closeEntry()
    }

    companion object {
        val ZIP = FileFilter("Zip archive", listOf("zip"))
        const val README = "README.txt"
        const val VERSIONS = "versions.txt"
        const val LOG = "log.txt"
        const val LINK_METRICS = "link-metrics.jsonl"
        const val METRIC_COUNTS = "metric-counts.txt"
        const val UNKNOWN_FRAMES = "unknown-frames.jsonl"
        const val FRAME_TRACE = "frame-trace.jsonl"

        fun readme(): String = """
            |NothingEven debug bundle (desktop)
            |
            |$VERSIONS        app, Java and OS versions; glasses model and firmware; ring firmware
            |$LOG             the app log kept in memory since start-up (oldest first)
            |$LINK_METRICS    link metrics (JSON Lines, kept capped on disk)
            |$METRIC_COUNTS   link metric counts since start-up
            |$UNKNOWN_FRAMES  frames nobody decodes yet, raw bytes in hex; they can contain text shown on the glasses
            |$FRAME_TRACE     only when Console > Frame trace was on: the last frames to and from each lens (raw hex)
            |
            |Masked (<redacted>): the stored API keys, passwords and tokens, and credentials in URLs.
            |Not included: config.toml, device addresses.
            |""".trimMargin()

        fun versionsText(s: DebugSnapshot): String = buildString {
            appendLine("app ${s.appVersion}")
            s.system.forEach { (k, v) -> appendLine("$k $v") }
            appendLine("backend ${s.mode}")
            s.capabilities?.let { c ->
                appendLine("glasses.model ${c.model}")
                appendLine("glasses.ports ${c.ports.size}")
            }
            val firmware = s.capabilities?.firmware.orEmpty() + s.glasses.firmware
            firmware.forEach { (lens, fw) -> appendLine("glasses.firmware.$lens $fw") }
            s.glasses.links.forEach { (lens, state) -> appendLine("glasses.link.$lens $state") }
            s.ring?.let { r ->
                appendLine("ring.link ${r.link}")
                r.firmware?.let { appendLine("ring.firmware $it") }
            }
        }

        fun countsText(counts: Map<String, Int>): String = counts.toSortedMap().entries.joinToString("") { "${it.key} ${it.value}\n" }

        fun logText(lines: List<LogLine>): String = lines.joinToString("") { "${it.at} ${it.text}\n" }

        /** The same fields as :core:data's JsonlUnknownLog, so one tool reads both. */
        fun unknownFrameLine(f: UnknownFrame): String = buildString {
            append("{\"at\":").append(json(f.at.toString()))
            append(",\"model\":").append(json(f.model.name))
            append(",\"channel\":").append(f.channel)
            append(",\"command\":").append(f.command?.toString() ?: "null")
            append(",\"firmware\":").append(f.firmware?.let(::json) ?: "null")
            append(",\"raw\":").append(json(f.raw.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }))
            append('}')
        }

        private fun json(s: String): String = buildString {
            append('"')
            s.forEach { c ->
                when {
                    c == '"' -> append("\\\"")
                    c == '\\' -> append("\\\\")
                    c < ' ' -> append("\\u%04x".format(c.code))
                    else -> append(c)
                }
            }
            append('"')
        }
    }
}

/** Java and OS, for the versions entry. */
internal fun systemInfo(): Map<String, String> = listOf("java.version", "java.vendor", "os.name", "os.version", "os.arch")
    .associateWith { System.getProperty(it) ?: "?" }
