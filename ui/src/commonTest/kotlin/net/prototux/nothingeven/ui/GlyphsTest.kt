package net.prototux.nothingeven.ui

import net.prototux.nothingeven.ui.common.Glyph
import net.prototux.nothingeven.ui.providers.ProviderReadiness
import net.prototux.nothingeven.ui.providers.ProvidersUi
import net.prototux.nothingeven.ui.providers.summaries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlyphsTest {
    @Test
    fun everyGlyphIsASevenBySevenDotGridWithSomethingLit() {
        Glyph.entries.forEach { g ->
            assertEquals(Glyph.GRID, g.rows.size, "$g rows")
            g.rows.forEach { row ->
                assertEquals(Glyph.GRID, row.length, "$g row '$row'")
                assertTrue(row.all { it == '#' || it == '.' }, "$g row '$row'")
            }
            assertTrue(g.dots.isNotEmpty(), "$g is blank")
        }
    }

    @Test
    fun noTwoGlyphsLookTheSame() {
        val shapes = Glyph.entries.groupBy { it.rows.toList() }.filterValues { it.size > 1 }
        assertTrue(shapes.isEmpty(), "same drawing: ${shapes.values}")
    }

    @Test
    fun aKindWithNoImplementationBuiltIsSummarisedAsUnavailable() {
        val s = summaries(ProvidersUi(missing = listOf("diarisation")))
        assertEquals(1, s.size)
        assertEquals(ProviderReadiness.Unavailable, s.single().readiness)
        assertEquals("Speaker separation", s.single().label)
    }
}
