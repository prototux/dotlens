package net.prototux.nothingeven.platform.desktop.ui.files

import java.awt.Frame
import java.nio.file.Path

/**
 * [primary] (the portal) first; when it cannot show a chooser, [fallback] (AWT) for that call. A cancel in
 * [primary] is the user's answer and is not retried.
 */
internal class FallbackFilePicker(
    private val primary: FilePicker,
    private val fallback: FilePicker,
    private val log: (String) -> Unit,
) : FilePicker {
    override suspend fun openFiles(title: String, filter: FileFilter?, multiple: Boolean): List<Path> =
        either { it.openFiles(title, filter, multiple) }

    override suspend fun saveFile(title: String, suggestedName: String, filter: FileFilter?): Path? =
        either { it.saveFile(title, suggestedName, filter) }

    override suspend fun pickFolder(title: String): Path? = either { it.pickFolder(title) }

    private suspend fun <T> either(call: suspend (FilePicker) -> T): T = try {
        call(primary)
    } catch (e: FilePickerException) {
        log("file chooser: ${e.message}; using the built-in chooser")
        call(fallback)
    }
}

/**
 * The desktop's file chooser: the xdg-desktop-portal one when the session has it, else AWT. The returned
 * picker owns the portal connection; close it with the app.
 */
fun desktopFilePicker(parent: () -> Frame?, log: (String) -> Unit): DesktopFilePicker {
    val awt = AwtFilePicker(parent)
    val bus = try {
        DbusPortalBus.connect()
    } catch (e: FilePickerException) {
        log("file chooser: no xdg-desktop-portal (${e.message}); using the built-in chooser")
        return DesktopFilePicker(awt, null)
    }
    return DesktopFilePicker(FallbackFilePicker(PortalFilePicker(bus), awt, log), bus)
}

/** A [FilePicker] with the connection it holds, if any. */
class DesktopFilePicker internal constructor(picker: FilePicker, private val connection: AutoCloseable?) :
    FilePicker by picker, AutoCloseable {
    override fun close() {
        connection?.close()
    }
}
