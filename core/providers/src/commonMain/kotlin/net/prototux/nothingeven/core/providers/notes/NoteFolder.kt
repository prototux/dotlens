package net.prototux.nothingeven.core.providers.notes

/** A file of a [NoteFolder]: name, modification time (epoch ms) and size. */
data class FolderFile(val name: String, val modifiedMs: Long, val size: Long) {
    /** What a write compares: a folder has no ETag, so mtime plus size (two writes in one mtime tick of the same size are missed). */
    val version: String get() = "$modifiedMs:$size"
}

/**
 * The folder of Markdown files the user picked (decision D29): an Android SAF tree with a persisted permission,
 * a directory on the desktop. Only `.md` files directly in it count. Calls throw on I/O failures (permission
 * revoked, folder gone); [MarkdownFolderNotes] turns that into results.
 */
interface NoteFolder {
    /** For logs and the UI, e.g. the directory path or the tree's display name. */
    val name: String

    suspend fun files(): List<FolderFile>

    /** Null when there is no such file. */
    suspend fun stat(name: String): FolderFile?

    /** Null when there is no such file. */
    suspend fun read(name: String): String?

    /** Creates or replaces [name] with [text] (UTF-8) and returns the file as written. */
    suspend fun write(name: String, text: String): FolderFile

    /** False when there was no such file. */
    suspend fun delete(name: String): Boolean
}
