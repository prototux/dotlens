package net.prototux.nothingeven.platform.desktop.ui.files

import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * [FilePicker] on the xdg-desktop-portal FileChooser: the desktop's own dialog (GNOME, KDE, ...), also inside
 * a sandbox. Folder selection needs FileChooser version 3; older portals throw so the caller can fall back.
 */
internal class PortalFilePicker(private val bus: PortalBus, private val io: CoroutineContext = Dispatchers.IO) : FilePicker {
    override suspend fun openFiles(title: String, filter: FileFilter?, multiple: Boolean): List<Path> =
        ask(PortalMethod.OpenFile, title, PortalOptions(multiple = multiple, filters = listOfNotNull(filter)))

    override suspend fun saveFile(title: String, suggestedName: String, filter: FileFilter?): Path? =
        ask(PortalMethod.SaveFile, title, PortalOptions(currentName = suggestedName, filters = listOfNotNull(filter))).firstOrNull()

    override suspend fun pickFolder(title: String): Path? {
        val version = withContext(io) { bus.version() }
        if (version < DIRECTORY_VERSION) throw FilePickerException("the portal's FileChooser is version $version; folders need $DIRECTORY_VERSION")
        return ask(PortalMethod.OpenFile, title, PortalOptions(directory = true)).firstOrNull()
    }

    private suspend fun ask(method: PortalMethod, title: String, options: PortalOptions): List<Path> {
        // Set inside the block: a cancel landing as withContext returns must still release an open dialog.
        var pending: PendingRequest? = null
        val response = try {
            withContext(io) { pending = bus.start(method, title, options) }
            pending!!.response.await()
        } finally {
            // On a cancel (the caller gave up) close() also takes the dialog away.
            pending?.let { p -> withContext(NonCancellable + io) { runCatching { p.close() } } }
        }
        return when (response.code) {
            CHOSEN -> response.uris.map(::pathOf)
            CANCELLED -> emptyList()
            else -> throw FilePickerException("the file chooser failed (portal response ${response.code})")
        }
    }

    companion object {
        private const val CHOSEN = 0
        private const val CANCELLED = 1
        const val DIRECTORY_VERSION = 3

        /** The portal answers `file://` URIs (a document-portal path inside a sandbox); anything else is refused. */
        fun pathOf(uri: String): Path {
            val parsed = try {
                URI(uri)
            } catch (e: URISyntaxException) {
                throw FilePickerException("the file chooser returned a malformed URI: $uri", e)
            }
            if (!parsed.scheme.equals("file", ignoreCase = true)) throw FilePickerException("not a local file: $uri")
            return try {
                Path.of(parsed)
            } catch (e: IllegalArgumentException) {
                // A host part or a query: not a path on this machine.
                throw FilePickerException("not a local file: $uri", e)
            }
        }
    }
}
