package net.prototux.nothingeven.platform.android.saf

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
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
 *
 * SAF has no lookup by name: finding one file means querying every child. A single call lists the tree each
 * time (other apps may have changed it); [batch] lists it once for a whole operation (the back-end's list, or
 * its check-then-write) and keeps that listing up to date with its own writes.
 */
class SafNoteFolder private constructor(context: Context, private val tree: Uri, private val treeId: String, private val io: CoroutineContext) :
    NoteFolder {
    private val resolver: ContentResolver = context.applicationContext.contentResolver
    private val root = DocumentsContract.buildDocumentUriUsingTree(tree, treeId)

    override val name: String = tree.lastPathSegment?.substringAfterLast(':')?.ifEmpty { null } ?: "picked folder"

    override suspend fun files(): List<FolderFile> = batch { it.files() }

    override suspend fun stat(name: String): FolderFile? = batch { it.stat(name) }

    override suspend fun read(name: String): String? = batch { it.read(name) }

    override suspend fun write(name: String, text: String): FolderFile = batch { it.write(name, text) }

    override suspend fun delete(name: String): Boolean = batch { it.delete(name) }

    override suspend fun <T> batch(block: suspend (NoteFolder) -> T): T = block(Batch())

    private class Doc(val uri: Uri, val file: FolderFile)

    /** One operation's view: the tree's `.md` children, listed on first use. */
    private inner class Batch : NoteFolder {
        override val name: String get() = this@SafNoteFolder.name
        private var listing: MutableMap<String, Doc>? = null

        private fun docs(): MutableMap<String, Doc> = listing ?: children().associateByTo(LinkedHashMap()) { it.file.name }.also { listing = it }

        override suspend fun files(): List<FolderFile> = withContext(io) { docs().values.map { it.file } }

        override suspend fun stat(name: String): FolderFile? = withContext(io) { docs()[name]?.file }

        override suspend fun read(name: String): String? = withContext(io) {
            val doc = docs()[name] ?: return@withContext null
            resolver.openInputStream(doc.uri)?.use { it.readBytes().decodeToString() } ?: throw FileNotFoundException(name)
        }

        override suspend fun write(name: String, text: String): FolderFile = withContext(io) {
            val uri = docs()[name]?.uri ?: DocumentsContract.createDocument(resolver, root, CREATE_TYPE, name) ?: throw FileNotFoundException(name)
            // "wt" truncates; plain "w" leaves old bytes past the new end on some providers.
            resolver.openOutputStream(uri, "wt")?.use { it.write(text.encodeToByteArray()) } ?: throw FileNotFoundException(name)
            // The provider may have changed the name (a clash it resolved): the stored name is the note's id.
            val written = document(uri) ?: throw FileNotFoundException(name)
            docs()[written.file.name] = written
            written.file
        }

        override suspend fun delete(name: String): Boolean = withContext(io) {
            val doc = docs()[name] ?: return@withContext false
            DocumentsContract.deleteDocument(resolver, doc.uri).also { if (it) docs().remove(name) }
        }

        override suspend fun <T> batch(block: suspend (NoteFolder) -> T): T = block(this)
    }

    /** `.md` documents directly in the tree; a revoked grant throws SecurityException. */
    private fun children(): List<Doc> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId)
        val cursor = resolver.query(children, COLUMNS, null, null, null) ?: return emptyList()
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) c.doc()?.let(::add)
            }
        }
    }

    /** One document's row, for the size and time a write left. */
    private fun document(uri: Uri): Doc? = resolver.query(uri, COLUMNS, null, null, null)?.use { c -> if (c.moveToFirst()) c.doc() else null }

    private fun Cursor.doc(): Doc? {
        val name = getString(1) ?: return null
        if (getString(4) == Document.MIME_TYPE_DIR || !name.endsWith(".md")) return null
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, getString(0))
        return Doc(uri, FolderFile(name, if (isNull(2)) 0 else getLong(2), if (isNull(3)) 0 else getLong(3)))
    }

    companion object {
        private const val CREATE_TYPE = "application/octet-stream"
        private val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE, Document.COLUMN_MIME_TYPE)

        /**
         * The folder `[notes] folder` names, or null (with the reason in [log]) when [value] is not a document
         * tree URI (a desktop path in an imported config, a hand edit) or its grant is no longer held.
         */
        fun open(context: Context, value: String, log: (String) -> Unit, io: CoroutineContext = Dispatchers.IO): SafNoteFolder? {
            val tree = Uri.parse(value)
            val treeId = try {
                if (tree.scheme != ContentResolver.SCHEME_CONTENT) null else DocumentsContract.getTreeDocumentId(tree)
            } catch (e: IllegalArgumentException) {
                null
            }
            if (treeId == null) {
                log("notes: [notes] folder is not a folder picked on this phone; pick the notes folder again")
                return null
            }
            if (!granted(context, tree)) {
                log("notes: the permission for the notes folder is gone (revoked or never kept); pick the folder again")
                return null
            }
            return SafNoteFolder(context, tree, treeId, io)
        }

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
