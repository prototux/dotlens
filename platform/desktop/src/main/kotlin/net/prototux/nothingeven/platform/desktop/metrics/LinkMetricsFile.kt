package net.prototux.nothingeven.platform.desktop.metrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE

/**
 * Link metrics as a capped rolling JSON Lines file (lines from `LinkMetricRecorder`, format `LinkMetricJson`).
 * Lines are appended to [CURRENT] in [dir]; once it would pass half of [capBytes] it replaces [PREVIOUS], so at
 * most [capBytes] are kept and the newest lines always survive. Not fsynced: a crash may lose the last lines,
 * never corrupt earlier ones. A failed write is logged and dropped, so a full disk cannot stall the link.
 *
 * Same as :platform:android's copy; both belong in :core:data next to `JsonlUnknownLog` (integrator note).
 */
class LinkMetricsFile(
    private val dir: Path,
    private val capBytes: Long = DEFAULT_CAP_BYTES,
    private val log: (String) -> Unit = {},
) {
    init {
        require(capBytes >= 2) { "capBytes must be at least 2" }
    }

    private val mutex = Mutex()
    private val current = dir.resolve(CURRENT)
    private val previous = dir.resolve(PREVIOUS)

    suspend fun append(lines: List<String>) {
        if (lines.isEmpty()) return
        val bytes = lines.joinToString(separator = "") { it + "\n" }.encodeToByteArray()
        locked {
            try {
                Files.createDirectories(dir)
                val size = if (Files.exists(current)) Files.size(current) else 0L
                if (size > 0 && size + bytes.size > capBytes / 2) Files.move(current, previous, REPLACE_EXISTING)
                Files.write(current, bytes, CREATE, WRITE, APPEND)
            } catch (e: IOException) {
                log("link metrics: ${e.message}, ${lines.size} lines dropped")
            }
        }
    }

    /** Writes every kept line, oldest first, to [out] (not closed). Returns the bytes written. */
    suspend fun exportTo(out: OutputStream): Long = locked {
        files().sumOf { Files.copy(it, out) }
    }

    /**
     * The export action: every kept line, oldest first, into [target], which is replaced atomically (a temporary
     * file next to it, then a rename), so a failed export never leaves a truncated file. Returns the bytes written;
     * throws [IOException] when the target cannot be written.
     */
    suspend fun exportTo(target: Path): Long = locked {
        val parent = target.toAbsolutePath().parent
        Files.createDirectories(parent)
        val tmp = Files.createTempFile(parent, ".${target.fileName}", ".tmp")
        try {
            val written = Files.newOutputStream(tmp).use { out -> files().sumOf { Files.copy(it, out) } }
            Files.move(tmp, target, REPLACE_EXISTING, ATOMIC_MOVE)
            written
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    /** Bytes currently kept. */
    suspend fun size(): Long = locked { files().sumOf { Files.size(it) } }

    suspend fun clear() = locked { files().forEach { Files.deleteIfExists(it) } }

    private fun files(): List<Path> = listOf(previous, current).filter { Files.isRegularFile(it) }

    private suspend fun <T> locked(block: () -> T): T = mutex.withLock { withContext(Dispatchers.IO) { block() } }

    companion object {
        const val CURRENT = "link-metrics.jsonl"
        const val PREVIOUS = "link-metrics.1.jsonl"

        /** Ours: an 8 h H2 wear writes about 1-2 MB, so this keeps a few days. */
        const val DEFAULT_CAP_BYTES: Long = 10L * 1000 * 1000
    }
}
