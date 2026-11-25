package net.prototux.nothingeven.platform.android.metrics

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream

/**
 * Saves a file the user asked to export into the shared Downloads collection: MediaStore needs no storage
 * permission there on API 29+ (minSdk is 31). The entry stays pending (hidden) until [write] has finished and is
 * deleted if it fails, so a half-written export never shows up. Whether MediaStore keeps an extension it does
 * not know (`.jsonl`) unchanged is unverified on devices.
 */
object DownloadsExport {
    /** Throws [IOException] when MediaStore refuses the entry or [write] fails; returns the new entry. */
    suspend fun save(context: Context, name: String, mime: String, write: suspend (OutputStream) -> Unit): Uri =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val pending = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, pending)
                ?: throw IOException("Downloads refused $name")
            try {
                val out = resolver.openOutputStream(uri) ?: throw IOException("cannot open $uri for writing")
                out.use { write(it) }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
}
