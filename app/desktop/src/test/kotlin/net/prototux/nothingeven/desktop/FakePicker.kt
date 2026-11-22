package net.prototux.nothingeven.desktop

import java.nio.file.Path
import net.prototux.nothingeven.platform.desktop.ui.files.FileFilter
import net.prototux.nothingeven.platform.desktop.ui.files.FilePicker
import net.prototux.nothingeven.platform.desktop.ui.files.FilePickerException

/** Answers every chooser with [answer] (null = the user cancelled), or fails when [broken]. */
internal class FakePicker(var answer: Path? = null, var broken: Boolean = false) : FilePicker {
    val suggested = mutableListOf<String>()

    override suspend fun openFiles(title: String, filter: FileFilter?, multiple: Boolean): List<Path> = listOfNotNull(pick())

    override suspend fun saveFile(title: String, suggestedName: String, filter: FileFilter?): Path? {
        suggested += suggestedName
        return pick()
    }

    override suspend fun pickFolder(title: String): Path? = pick()

    private fun pick(): Path? {
        if (broken) throw FilePickerException("no display")
        return answer
    }
}
