package net.prototux.nothingeven.core.data

import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.WRITE

/**
 * Replaces [file] with what [write] produces, so a reader (or a crash) sees the old or the new content,
 * never a mix: write a temp file in the same directory, fsync it, rename it over [file]. The temp file is
 * created owner-only on POSIX, so the result is too. Throws [java.io.IOException]; the temp file never
 * lingers.
 */
internal fun writeAtomically(file: Path, write: (OutputStream) -> Unit) {
    val dir = file.toAbsolutePath().parent
    Files.createDirectories(dir)
    val tmp = Files.createTempFile(dir, ".${file.fileName}.", ".tmp")
    try {
        FileChannel.open(tmp, WRITE).use { channel ->
            // Not closed separately: closing it would close the channel before force().
            val out = Channels.newOutputStream(channel).buffered()
            write(out)
            out.flush()
            channel.force(true)
        }
        // No fallback: a rename inside one directory is atomic on every file system we run on, and a
        // non-atomic copy is exactly what this function exists to avoid.
        Files.move(tmp, file, ATOMIC_MOVE)
    } finally {
        Files.deleteIfExists(tmp)
    }
}

internal fun writeAtomically(file: Path, bytes: ByteArray) = writeAtomically(file) { it.write(bytes) }
