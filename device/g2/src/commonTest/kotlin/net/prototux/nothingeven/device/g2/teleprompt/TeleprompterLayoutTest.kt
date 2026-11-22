package net.prototux.nothingeven.device.g2.teleprompt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TeleprompterLayoutTest {
    @Test
    fun wordsWrapAtTheLineWidthAndParagraphsAndBlankLinesStay() {
        val text = "one two three four five six seven\r\n\nlast"
        val l = TeleprompterLayout.of(text, width = 13)
        assertEquals(listOf("one two three", "four five six", "seven", "", "last"), l.lines.map { it.text })
        assertEquals(listOf(0, 14, 28, 35, 36), l.lines.map { it.start })
        assertEquals("four", text.substring(l.lines[1].start, l.lines[1].start + 4))
    }

    @Test
    fun aWordLongerThanALineGetsItsOwnLine() {
        val l = TeleprompterLayout.of("a supercalifragilistic b", width = 5)
        assertEquals(listOf("a", "supercalifragilistic", "b"), l.lines.map { it.text })
    }

    @Test
    fun pagesCarryTenLinesWithoutALeadingNewlineAndATrailingSpaceNewline() {
        val text = (1..25).joinToString("\n") { "line $it" }
        val l = TeleprompterLayout.of(text)
        assertEquals(3, l.pageCount)
        assertEquals(10, l.page(1).size)
        assertEquals(5, l.page(2).size)
        val page = l.pageText(0)
        assertTrue(page.startsWith("line 1\n"))
        assertTrue(page.endsWith("line 10 \n"))
    }

    @Test
    fun anEmptyScriptIsOneEmptyPage() {
        val l = TeleprompterLayout.of("")
        assertEquals(1, l.pageCount)
        assertEquals(" \n", l.pageText(0))
    }

    @Test
    fun aPageIsCutToTheFirmwareBufferOnACharacterBoundary() {
        val l = TeleprompterLayout.of((1..10).joinToString("\n") { "€".repeat(40) }, width = 40)
        val bytes = l.pageText(0).encodeToByteArray()
        assertTrue(bytes.size <= TeleprompterLayout.MAX_PAGE_BYTES)
        assertEquals(l.pageText(0), bytes.decodeToString())
    }

    @Test
    fun offsetsMapToTheLineShowingThem() {
        val l = TeleprompterLayout.of("aaa bbb ccc ddd", width = 7)
        assertEquals(listOf(0, 8), l.lines.map { it.start })
        assertEquals(0, l.lineAt(0))
        assertEquals(0, l.lineAt(7))
        assertEquals(1, l.lineAt(8))
        assertEquals(1, l.lineAt(1_000))
        assertEquals(8, l.offsetOf(1))
        assertEquals(8, l.offsetOf(99))
    }

    @Test
    fun theAutoIntervalCountsThisScriptsWordsPerLine() {
        val l = TeleprompterLayout.of("a b c d\n\ne f g h", width = 7)
        assertEquals(4.0, l.wordsPerLine)
        // 120 wpm, 4 words a line: 2 s per line. v1's floor of 30 wpm applies below it.
        assertEquals(2_000, TelepromptMessages.scrollIntervalMs(120, l.wordsPerLine))
        assertEquals(8_000, TelepromptMessages.scrollIntervalMs(10, l.wordsPerLine))
    }
}
