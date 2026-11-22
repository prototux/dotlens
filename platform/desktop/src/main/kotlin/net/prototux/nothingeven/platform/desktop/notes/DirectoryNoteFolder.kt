package net.prototux.nothingeven.platform.desktop.notes

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.providers.notes.FolderFile
import net.prototux.nothingeven.core.providers.notes.NoteFolder
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * The desktop's notes folder (D29): a plain directory, shared with any editor or Syncthing. Writes go to a
 * temporary file in the same directory and are moved over the note, so a reader never sees half a file. Names
 * with a path separator are refused (a note id is a file name, never a path).
 */
class DirectoryNoteFolder(private val dir: Path, private val io: CoroutineContext = Dispatchers.IO) : NoteFolder {
    override val name: String = dir.toString()

    override suspend fun files(): List<FolderFile> = withContext(io) {
        dir.listDirectoryEntries("*.md").filter { it.isRegularFile() }.mapNotNull { stat(it) }
    }

    override suspend fun stat(name: String): FolderFile? = withContext(io) { stat(file(name)) }

    override suspend fun read(name: String): String? = withContext(io) {
        try {
            file(name).readText()
        } catch (e: NoSuchFileException) {
            null
        }
    }

    override suspend fun write(name: String, text: String): FolderFile = withContext(io) {
        val target = file(name)
        val tmp = Files.createTempFile(dir, ".$name.", ".tmp")
        try {
            tmp.writeText(text)
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(tmp)
        }
        stat(target) ?: throw NoSuchFileException(name)
    }

    override suspend fun delete(name: String): Boolean = withContext(io) { Files.deleteIfExists(file(name)) }

    private fun file(name: String): Path {
        require(name.isNotEmpty() && '/' !in name && '\\' !in name && name != "." && name != "..") { "not a file name" }
        return dir.resolve(name)
    }

    private fun stat(p: Path): FolderFile? = try {
        val a = Files.readAttributes(p, BasicFileAttributes::class.java)
        FolderFile(p.name, a.lastModifiedTime().toMillis(), a.size())
    } catch (e: NoSuchFileException) {
        null
    }
}
