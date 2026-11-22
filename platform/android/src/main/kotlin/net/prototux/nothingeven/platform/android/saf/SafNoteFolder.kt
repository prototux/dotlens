package net.prototux.nothingeven.platform.android.saf

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.providers.notes.FolderFile
import net.prototux.nothingeven.core.providers.notes.NoteFolder
import java.io.FileNotFoundException
import kotlin.coroutines.CoroutineContext

/**
 * The notes folder the user picked with `ACTION_OPEN_DOCUMENT_TREE` (D29), through the Storage Access Framework.
 * [persist] keeps the read/write grant across reboots; the tree URI goes to `[notes] folder`. New files are
 * created as `application/octet-stream` so providers keep the `.md` name as given (a `text/markdown` type may get
 * an extension appended where the platform has no mapping for it; unverified per provider).
 */
class SafNoteFolder(context: Context, private val tree: Uri, private val io: CoroutineContext = Dispatchers.IO) : NoteFolder {
    private val resolver: ContentResolver = context.applicationContext.contentResolver
    private val treeId = DocumentsContract.getTreeDocumentId(tree)
    private val root = DocumentsContract.buildDocumentUriUsingTree(tree, treeId)

    override val name: String = tree.lastPathSegment?.substringAfterLast(':')?.ifEmpty { null } ?: "picked folder"

    override suspend fun files(): List<FolderFile> = withContext(io) { children().map { it.file } }

    override suspend fun stat(name: String): FolderFile? = withContext(io) { find(name)?.file }

    override suspend fun read(name: String): String? = withContext(io) {
        val doc = find(name) ?: return@withContext null
        resolver.openInputStream(doc.uri)?.use { it.readBytes().decodeToString() } ?: throw FileNotFoundException(name)
    }

    override suspend fun write(name: String, text: String): FolderFile = withContext(io) {
        val uri = find(name)?.uri ?: DocumentsContract.createDocument(resolver, root, CREATE_TYPE, name) ?: throw FileNotFoundException(name)
        // "wt" truncates; plain "w" leaves old bytes past the new end on some providers.
        resolver.openOutputStream(uri, "wt")?.use { it.write(text.encodeToByteArray()) } ?: throw FileNotFoundException(name)
        find(name)?.file ?: throw FileNotFoundException(name)
    }

    override suspend fun delete(name: String): Boolean = withContext(io) {
        val doc = find(name) ?: return@withContext false
        DocumentsContract.deleteDocument(resolver, doc.uri)
    }

    private class Doc(val uri: Uri, val file: FolderFile)

    private fun find(name: String): Doc? = children().firstOrNull { it.file.name == name }

    /** `.md` documents directly in the tree; a revoked grant throws SecurityException. */
    private fun children(): List<Doc> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId)
        val cursor = resolver.query(children, COLUMNS, null, null, null) ?: return emptyList()
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    if (c.getString(4) == Document.MIME_TYPE_DIR || !name.endsWith(".md")) continue
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                    add(Doc(uri, FolderFile(name, if (c.isNull(2)) 0 else c.getLong(2), if (c.isNull(3)) 0 else c.getLong(3))))
                }
            }
        }
    }

    companion object {
        private const val CREATE_TYPE = "application/octet-stream"
        private val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE, Document.COLUMN_MIME_TYPE)

        /** Keeps the grant of a tree the user just picked; returns false when the picker gave no persistable grant. */
        fun persist(context: Context, tree: Uri): Boolean = try {
            context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            true
        } catch (e: SecurityException) {
            false
        }

        /** True while the grant for [tree] is still held (the user can revoke it in the system settings). */
        fun granted(context: Context, tree: Uri): Boolean =
            context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission && it.isWritePermission }
    }
}
