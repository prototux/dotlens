package net.prototux.nothingeven.platform.desktop.notes

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.notes.MarkdownFolderNotes
import net.prototux.nothingeven.core.providers.notes.NoteWrite
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class DirectoryNoteFolderTest {
    private val dir: Path = createTempDirectory("ne-notes")
    private val folder = DirectoryNoteFolder(dir, EmptyCoroutineContext)
    private val notes = MarkdownFolderNotes(folder)

    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    private suspend fun list() = (notes.list() as ProviderResult.Ok).value

    @Test
    fun notesAreTheMarkdownFilesOfTheDirectory() = runTest {
        dir.resolve("todo.md").writeText("# Todo\n\n- [ ] call\n")
        dir.resolve("photo.jpg").writeText("x")
        Files.createDirectory(dir.resolve("sub.md"))
        val all = list()
        assertEquals(listOf("todo.md"), all.map { it.id })
        assertEquals("- [ ] call", all.single().body)
    }

    @Test
    fun aWriteGoesToTheFileAndLeavesNoTemporaryFileBehind() = runTest {
        val saved = assertIs<NoteWrite.Saved>(notes.create("Groceries", "milk"))
        assertEquals("groceries.md", saved.note.id)
        assertEquals("# Groceries\n\nmilk\n", dir.resolve("groceries.md").readText())
        assertEquals(listOf("groceries.md"), dir.listDirectoryEntries().map { it.fileName.toString() })
    }

    @Test
    fun anEditorSavingTheFileMeanwhileIsAConflict() = runTest {
        dir.resolve("g.md").writeText("# G\n\nmilk\n")
        val read = list().single()
        val file = dir.resolve("g.md")
        file.writeText("# G\n\nmilk\ncheese\n")
        // Same-second writes on coarse file systems: move the mtime on explicitly.
        Files.setLastModifiedTime(file, FileTime.fromMillis(Files.getLastModifiedTime(file).toMillis() + 2_000))
        val w = notes.update(read, "G", "milk\nbread", pinned = false)
        assertEquals("milk\ncheese", assertIs<NoteWrite.Conflict>(w).current?.body)
        assertTrue("cheese" in file.readText())
    }

    @Test
    fun namesWithAPathAreRefused() = runTest {
        assertFailsWith<IllegalArgumentException> { folder.read("../secrets.md") }
        assertFailsWith<IllegalArgumentException> { folder.write("a/b.md", "x") }
    }
}
