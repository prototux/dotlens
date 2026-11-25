package net.prototux.nothingeven.ui.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DotMatrixTest {
    @Test
    fun everyGlyphIsSevenRowsOfOneWidthMadeOfDotsAndBlanks() {
        for ((char, rows) in DotFont.glyphs) {
            assertEquals(DotFont.ROWS, rows.size, "'$char' rows")
            assertEquals(1, rows.map { it.length }.distinct().size, "'$char' has ragged rows")
            assertTrue(rows.all { row -> row.all { it == '#' || it == '.' } }, "'$char' has stray characters")
        }
    }

    @Test
    fun everyDigitIsDrawnAndNoTwoLookAlike() {
        val digits = ('0'..'9').map { DotFont.glyphs.getValue(it) }
        assertTrue(digits.all { glyph -> glyph.any { '#' in it } })
        assertEquals(10, digits.distinct().size)
    }

    @Test
    fun clockAndBatteryFiguresAreSupportedAndLettersAreNot() {
        assertTrue(DotFont.supports("09:41"))
        assertTrue(DotFont.supports("85%"))
        assertTrue(DotFont.supports("21°"))
        assertFalse(DotFont.supports("85 bpm"), "letters fall back to the figure font")
        assertFalse(DotFont.supports(""), "nothing to draw")
    }

    @Test
    fun glyphsAreSpacedByOneBlankColumn() {
        // '1' is 5 wide, ':' is 1 wide: 5 + 1 + 1 + 1 + 5.
        val layout = DotFont.layout("1:1")
        assertEquals(13, layout.columns)
        assertEquals(DotFont.ROWS, layout.rows)
        val colon = layout.lit.filter { it.column == 6 }.map { it.row }
        assertEquals(listOf(2, 4), colon)
        assertTrue(layout.lit.none { it.column == 5 || it.column == 7 }, "the gaps stay blank")
    }

    @Test
    fun litDotsMatchTheGlyph() {
        val one = DotFont.layout("1")
        val expected = DotFont.glyphs.getValue('1').flatMapIndexed { row, line ->
            line.mapIndexedNotNull { col, cell -> if (cell == '#') Dot(col, row) else null }
        }
        assertEquals(expected.toSet(), one.lit.toSet())
    }

    @Test
    fun anUnknownCharacterIsRefused() {
        assertFailsWith<IllegalArgumentException> { DotFont.layout("4x") }
    }
}
