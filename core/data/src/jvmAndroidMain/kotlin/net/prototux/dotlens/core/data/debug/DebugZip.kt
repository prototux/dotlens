package net.prototux.nothingeven.core.data.debug

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.writeAtomically
import java.io.OutputStream
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Writes the debug bundle's [DebugEntry] files as one zip (D43). */
object DebugZip {
    const val MIME = "application/zip"

    /** Into [out] (Android: a MediaStore Downloads entry); [out] is left open for the caller to close. */
    fun write(entries: List<DebugEntry>, out: OutputStream) {
        val zip = ZipOutputStream(out)
        for (e in entries) {
            zip.putNextEntry(ZipEntry(e.name))
            zip.write(e.bytes)
            zip.closeEntry()
        }
        zip.finish()
        zip.flush()
    }

    /** To the path the user chose (desktop), replacing it atomically. Throws [java.io.IOException]. */
    suspend fun save(target: Path, entries: List<DebugEntry>) {
        withContext(Dispatchers.IO) { writeAtomically(target) { write(entries, it) } }
    }
}
