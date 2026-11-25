package net.prototux.nothingeven.core.data

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import kotlin.io.path.listDirectoryEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog

/**
 * [UnknownLog] as rolling JSON Lines segments in [dir] (decision D23: local only, capped, exported on
 * request). Each frame is one line `{"at","model","channel","command","firmware","raw"}` with `raw` in hex.
 * When the current segment reaches [segmentBytes] a new one starts; the oldest segments are deleted
 * while the total exceeds [capBytes]. The frames can hold transcripts, so nothing here leaves the device
 * except through [exportTo].
 *
 * Lines are appended without fsync: a crash may lose the last frames, never corrupt earlier lines.
 * A failed write is reported through [log] and dropped, so a full disk cannot stall the link.
 */
class JsonlUnknownLog(
    private val dir: Path,
    private val capBytes: Long = DEFAULT_CAP_BYTES,
    private val segmentBytes: Long = capBytes / 10,
    private val log: (String) -> Unit = {},
) : UnknownLog {
    init {
        require(segmentBytes in 1L..capBytes) { "segmentBytes must be in 1..capBytes" }
    }

    private val mutex = Mutex()

    override suspend fun record(frame: UnknownFrame) {
        val line = (Json.encodeToString(Line.serializer(), frame.toLine()) + "\n").encodeToByteArray()
        mutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    append(line)
                    prune()
                } catch (e: IOException) {
                    log("unknown-frame log: ${e.message}, frame dropped")
                }
            }
        }
    }

    /** Writes every stored frame, oldest first, to [target] (replaced atomically). Returns the bytes written. */
    suspend fun exportTo(target: Path): Long = mutex.withLock {
        withContext(Dispatchers.IO) {
            var written = 0L
            writeAtomically(target) { out -> segments().forEach { written += Files.copy(it, out) } }
            written
        }
    }

    /** Deletes every stored frame. */
    suspend fun clear() = mutex.withLock {
        withContext(Dispatchers.IO) { segments().forEach { Files.deleteIfExists(it) } }
    }

    /** Bytes currently stored. */
    suspend fun size(): Long = mutex.withLock { withContext(Dispatchers.IO) { segments().sumOf { Files.size(it) } } }

    private fun append(line: ByteArray) {
        Files.createDirectories(dir)
        val current = segments().lastOrNull()
        val full = current != null && Files.size(current) > 0 && Files.size(current) + line.size > segmentBytes
        val target = if (current == null || full) dir.resolve(segmentName((current?.let(::indexOf) ?: 0L) + 1)) else current
        Files.write(target, line, CREATE, WRITE, APPEND)
    }

    private fun prune() {
        val all = segments()
        var total = all.sumOf { Files.size(it) }
        for (segment in all.dropLast(1)) {
            if (total <= capBytes) break
            total -= Files.size(segment)
            Files.delete(segment)
        }
    }

    /** Segment files, oldest first. */
    private fun segments(): List<Path> {
        if (!Files.isDirectory(dir)) return emptyList()
        return dir.listDirectoryEntries("unknown-frames-*.jsonl").filter { indexOf(it) != null }.sortedBy { indexOf(it) }
    }

    private fun indexOf(path: Path): Long? = SEGMENT.matchEntire(path.fileName.toString())?.groupValues?.get(1)?.toLongOrNull()

    private fun segmentName(index: Long) = "unknown-frames-${index.toString().padStart(6, '0')}.jsonl"

    companion object {
        /** 50 MB (decision D23). */
        const val DEFAULT_CAP_BYTES: Long = 50L * 1000 * 1000
        private val SEGMENT = Regex("""unknown-frames-(\d+)\.jsonl""")
    }
}

@Serializable
private class Line(
    val at: String,
    val model: String,
    val channel: Int,
    val command: Int?,
    val firmware: String?,
    val raw: String,
)

private fun UnknownFrame.toLine() = Line(at.toString(), model.name, channel, command, firmware, raw.toHex())

private fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
