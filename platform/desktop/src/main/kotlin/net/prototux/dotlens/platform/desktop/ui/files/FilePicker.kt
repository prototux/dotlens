package net.prototux.nothingeven.platform.desktop.ui.files

import java.io.IOException
import java.nio.file.Path

/** The chooser could not be shown or answered with something unusable; a cancel is not a failure. */
class FilePickerException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Files whose name ends with one of [extensions] (without the dot, matched ignoring case). */
data class FileFilter(val label: String, val extensions: List<String>) {
    fun accepts(name: String): Boolean = extensions.any { name.endsWith(".$it", ignoreCase = true) }

    /** Glob patterns as the portal takes them (`*.zip`). */
    val globs: List<String> get() = extensions.map { "*.$it" }
}

/**
 * The desktop's native file choosers. Each call suspends until the user answers: an empty list or null is a
 * cancel; a chooser that cannot be shown throws [FilePickerException].
 */
interface FilePicker {
    suspend fun openFiles(title: String, filter: FileFilter? = null, multiple: Boolean = false): List<Path>

    /** [suggestedName] pre-fills the name field; the chooser asks before replacing an existing file. */
    suspend fun saveFile(title: String, suggestedName: String, filter: FileFilter? = null): Path?

    suspend fun pickFolder(title: String): Path?
}
