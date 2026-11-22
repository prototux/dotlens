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
        // The user's own `pinned:` key changes value in place; nothing else in the front matter moves.
        assertEquals("---\ntags: [home]\npinned: false\n---\n# Groceries\n\nmilk\nbread\n", folder.texts["g.md"])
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
        assertTrue(saved.note.pinned)
        // No front matter is made for the pin: the app keeps it.
        assertEquals("# Shopping list!\n\neggs\n", folder.texts["shopping-list-2.md"])
        assertTrue(backend.list().ok().value.single { it.id == "shopping-list-2.md" }.pinned)
        assertEquals("note", MarkdownNote.stem("!!!"))
        assertEquals("café-über", MarkdownNote.stem("Café / Über"))
    }

    @Test
    fun anEditKeepsTheFilesLineEndsSpacingAndMissingFinalNewline() = runTest {
        val folder = MemoryFolder()
        val original = "---\r\ntags: [home]\r\n---\r\n\r\n#  Groceries\r\n\r\n\r\n- milk\r\n- eggs"
        folder.put("g.md", original)
        val backend = MarkdownFolderNotes(folder)
        val note = backend.list().ok().value.single()
        assertEquals("Groceries", note.title)
        assertEquals("- milk\n- eggs", note.body)
        assertIs<NoteWrite.Saved>(backend.update(note, "Groceries", "- milk\n- eggs\n- bread", pinned = false))
        assertEquals("---\r\ntags: [home]\r\n---\r\n\r\n#  Groceries\r\n\r\n\r\n- milk\r\n- eggs\r\n- bread", folder.texts["g.md"])
    }

    @Test
    fun pinningAFileWithoutAPinnedKeyLeavesTheFileAlone() = runTest {
        val folder = MemoryFolder()
        val pins = MemoryNotePins()
        folder.put("idea.md", "Just a line\nand another")
        val backend = MarkdownFolderNotes(folder, pins)
        val note = backend.list().ok().value.single()
        val writes = folder.writes
        val pinned = assertIs<NoteWrite.Saved>(backend.pin(note, true)).note
        assertTrue(pinned.pinned)
        assertEquals(writes, folder.writes, "not written")
        assertEquals("Just a line\nand another", folder.texts["idea.md"])
        assertEquals(setOf("idea.md"), pins.pinned())
        assertTrue(backend.list().ok().value.single().pinned)
        assertIs<NoteWrite.Saved>(backend.pin(pinned, false))
        assertTrue(pins.pinned().isEmpty())
    }

    @Test
    fun aNewTitleOnAFileWithoutHeadingAddsOnlyTheHeading() = runTest {
        val folder = MemoryFolder()
        folder.put("idea.md", "---\nauthor: me\n---\nJust a line\nand another")
        val backend = MarkdownFolderNotes(folder)
        val note = backend.list().ok().value.single()
        assertIs<NoteWrite.Saved>(backend.update(note, "An idea", note.body, note.pinned))
        assertEquals("---\nauthor: me\n---\n# An idea\n\nJust a line\nand another", folder.texts["idea.md"])
    }

    @Test
    fun aBodyAddedUnderABareHeadingGetsItsBlankLine() = runTest {
        val folder = MemoryFolder()
        folder.put("t.md", "# Todo")
        val backend = MarkdownFolderNotes(folder)
        val note = backend.list().ok().value.single()
        assertEquals("", note.body)
        assertIs<NoteWrite.Saved>(backend.update(note, "Todo", "call Bob", false))
        assertEquals("# Todo\n\ncall Bob\n", folder.texts["t.md"])
    }

    @Test
    fun eachOperationIsOneFolderBatch() = runTest {
        val folder = MemoryFolder()
        repeat(5) { folder.put("n$it.md", "# N$it\n") }
        val backend = MarkdownFolderNotes(folder)
        val notes = backend.list().ok().value
        assertEquals(1, folder.batches)
        backend.update(notes.first(), "Changed", "x", false)
        assertEquals(2, folder.batches)
    }

    private suspend fun NotesBackend.pin(n: Note, pinned: Boolean) = update(n, n.title, n.body, pinned)
}
