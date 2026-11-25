package net.prototux.nothingeven.platform.desktop.ui.files

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class FallbackFilePickerTest {
    private class Fixed(val answer: Path?, val fails: Boolean = false) : FilePicker {
        var calls = 0

        override suspend fun openFiles(title: String, filter: FileFilter?, multiple: Boolean) = listOfNotNull(pick())
        override suspend fun saveFile(title: String, suggestedName: String, filter: FileFilter?) = pick()
        override suspend fun pickFolder(title: String) = pick()

        private fun pick(): Path? {
            calls++
            if (fails) throw FilePickerException("no portal")
            return answer
        }
    }

    @Test
    fun aFailingPortalFallsBackForThatCall() = runTest {
        val log = mutableListOf<String>()
        val awt = Fixed(Path.of("/home/me/notes"))
        val picker = FallbackFilePicker(Fixed(null, fails = true), awt, log::add)
        assertEquals(Path.of("/home/me/notes"), picker.pickFolder("Notes folder"))
        assertEquals(1, awt.calls)
        assertTrue(log.single().contains("no portal"))
    }

    @Test
    fun aCancelInThePortalIsNotRetried() = runTest {
        val awt = Fixed(Path.of("/elsewhere"))
        val picker = FallbackFilePicker(Fixed(null), awt) {}
        assertNull(picker.saveFile("Export", "x.zip"))
        assertEquals(emptyList(), picker.openFiles("Import"))
        assertEquals(0, awt.calls)
    }
}
