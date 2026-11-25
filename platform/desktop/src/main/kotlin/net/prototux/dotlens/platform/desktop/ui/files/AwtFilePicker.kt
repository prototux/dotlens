package net.prototux.nothingeven.platform.desktop.ui.files

import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.io.File
import java.nio.file.Path
import javax.swing.JFileChooser
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * [FilePicker] on AWT: [FileDialog] (the GTK chooser on Linux when GTK loads) for files, Swing's
 * [JFileChooser] for folders, which [FileDialog] cannot pick outside macOS. Modal to [parent] when it is set.
 */
class AwtFilePicker(private val parent: () -> Frame? = { null }) : FilePicker {
    override suspend fun openFiles(title: String, filter: FileFilter?, multiple: Boolean): List<Path> = onEdt {
        val dialog = FileDialog(parent(), title, FileDialog.LOAD)
        dialog.isMultipleMode = multiple
        filter?.let { f -> dialog.setFilenameFilter { _, name -> f.accepts(name) } }
        dialog.isVisible = true
        dialog.files.map(File::toPath)
    }

    override suspend fun saveFile(title: String, suggestedName: String, filter: FileFilter?): Path? = onEdt {
        val dialog = FileDialog(parent(), title, FileDialog.SAVE)
        dialog.file = suggestedName
        filter?.let { f -> dialog.setFilenameFilter { _, name -> f.accepts(name) } }
        dialog.isVisible = true
        val name = dialog.file ?: return@onEdt null
        Path.of(dialog.directory ?: "", name)
    }

    override suspend fun pickFolder(title: String): Path? = onEdt {
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
        }
        if (chooser.showDialog(parent(), "Choose") == JFileChooser.APPROVE_OPTION) chooser.selectedFile?.toPath() else null
    }

    /** Runs a modal dialog on the event thread; the dialog pumps events itself, so the window stays painted. */
    private suspend fun <T> onEdt(show: () -> T): T {
        if (GraphicsEnvironment.isHeadless()) throw FilePickerException("no display for a file chooser")
        return suspendCancellableCoroutine { cont ->
            EventQueue.invokeLater {
                try {
                    cont.resume(show())
                } catch (e: Exception) {
                    cont.resumeWithException(FilePickerException("file chooser: ${e.message ?: e::class.simpleName}", e))
                }
            }
        }
    }
}
