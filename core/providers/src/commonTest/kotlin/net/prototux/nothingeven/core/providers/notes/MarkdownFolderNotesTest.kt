package net.prototux.nothingeven.core.providers.notes

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.ok
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkdownFolderNotesTest {
    @Test
    fun filesFromOtherEditorsReadWithOrWithoutHeadingAndFrontMatter() = runTest {
        val folder = MemoryFolder()
        folder.put("groceries.md", "---\ntags: [home]\npinned: true\n---\n# Groceries\n\n- milk\n- eggs\n")
        folder.put("idea.md", "Just a line\nand another")
        folder.put("readme.txt", "not a note")
        val notes = MarkdownFolderNotes(folder).list().ok().value.associateBy { it.id }
        assertEquals(setOf("groceries.md", "idea.md"), notes.keys)
        assertEquals("Groceries", notes.getValue("groceries.md").title)
        assertEquals("- milk\n- eggs", notes.getValue("groceries.md").body)
        assertTrue(notes.getValue("groceries.md").pinned)
        assertEquals("idea", notes.getValue("idea.md").title)
        assertEquals("Just a line\nand another", notes.getValue("idea.md").body)
    }

    @Test
    fun anUpdateKeepsOtherFrontMatterAndUnpinning() = runTest {
        val folder = MemoryFolder()
        folder.put("g.md", "---\ntags: [home]\npinned: true\n---\n# Groceries\n\nmilk\n")
        val backend = MarkdownFolderNotes(folder)
        val note = backend.list().ok().value.single()
        assertIs<NoteWrite.Saved>(backend.update(note, "Groceries", "milk\nbread", pinned = false))
        assertEquals("---\ntags: [home]\n---\n# Groceries\n\nmilk\nbread\n", folder.texts["g.md"])
    }

    @Test
    fun aFileChangedByAnotherAppIsAConflictAndIsNotOverwritten() = runTest {
        val folder = MemoryFolder()
        folder.put("g.md", "# Groceries\n\nmilk\n")
        val backend = MarkdownFolderNotes(folder)
        val read = backend.list().ok().value.single()
        folder.put("g.md", "# Groceries\n\nmilk\ncheese\n")
        val w = backend.update(read, "Groceries", "milk\nbread", pinned = true)
        assertEquals("milk\ncheese", assertIs<NoteWrite.Conflict>(w).current?.body)
        assertEquals("# Groceries\n\nmilk\ncheese\n", folder.texts["g.md"])

        folder.delete("g.md")
        assertNull(assertIs<NoteWrite.Conflict>(backend.update(read, "x", "y", false)).current)
    }

    @Test
    fun newNotesGetAFreeNameFromTheirTitle() = runTest {
        val folder = MemoryFolder()
        folder.put("shopping-list.md", "# Shopping list\n")
        val backend = MarkdownFolderNotes(folder)
        val saved = assertIs<NoteWrite.Saved>(backend.create("Shopping list!", "eggs", pinned = true))
        assertEquals("shopping-list-2.md", saved.note.id)
        assertEquals("---\npinned: true\n---\n# Shopping list!\n\neggs\n", folder.texts["shopping-list-2.md"])
        assertEquals("note", MarkdownNote.stem("!!!"))
        assertEquals("café-über", MarkdownNote.stem("Café / Über"))
    }
}
