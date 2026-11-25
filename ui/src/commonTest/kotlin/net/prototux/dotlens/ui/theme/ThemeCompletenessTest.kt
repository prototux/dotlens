package net.prototux.nothingeven.ui.theme

import androidx.compose.material3.contentColorFor
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import net.prototux.nothingeven.ui.model.ThemeId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every theme defines every token: no role is left to Material's baseline purple or unspecified. */
class ThemeCompletenessTest {
    @Test
    fun everyColourRoleIsAnOpaqueColour() {
        val bad = allSpecs().flatMap { spec ->
            spec.colors.slots().filter { (_, c) -> !c.isSpecified || c.alpha != 1f }.map { "${spec.label} ${it.first}" }
        }
        assertTrue(bad.isEmpty(), "unspecified or translucent: $bad")
    }

    @Test
    fun nothingUsesOnlyGreysAndItsRed() {
        val reds = setOf(NothingSpec.RED, NothingSpec.RED_ON_DARK)
        assertRolesWithin(ThemeId.Nothing, reds)
    }

    @Test
    fun evenUsesOnlyGreysAndItsTokens() {
        val accents = with(EvenSpec.Tokens) { setOf(TC_RED, TC_GREEN, BC_ACCENT) } +
            with(EvenSpec.Aa) { setOf(TC_RED, TC_GREEN) }
        assertRolesWithin(ThemeId.Even, accents)
    }

    /**
     * Material picks the text on a container by matching its colour against the roles in a fixed order, error
     * container before the surfaces: a surface sharing the error container's colour got red text everywhere.
     */
    @Test
    fun noSurfaceTakesTheErrorText() {
        val bad = allSpecs().flatMap { spec ->
            val c = spec.colors
            listOf(
                c.background, c.surface, c.surfaceVariant, c.surfaceBright, c.surfaceDim, c.surfaceContainerLowest,
                c.surfaceContainerLow, c.surfaceContainer, c.surfaceContainerHigh, c.surfaceContainerHighest,
            ).filter { c.contentColorFor(it) == c.onErrorContainer }.map { "${spec.label} $it" }
        }
        assertTrue(bad.isEmpty(), "surfaces with the error text colour: $bad")
    }

    @Test
    fun materialWithoutWallpaperIsTheBaselinePalette() {
        val spec = ThemeSpecs.build(ThemeId.Material, dark = false, testFonts)
        assertEquals(lightColorScheme().slots(), spec.colors.slots())
    }

    @Test
    fun materialComponentsFollowTheWallpaperScheme() {
        val wallpaper = lightColorScheme(surfaceContainerHighest = Color(0xFF123456), primary = Color(0xFF654321))
        val spec = ThemeSpecs.build(ThemeId.Material, dark = false, testFonts, wallpaper)
        assertEquals(Color(0xFF123456), spec.components.card.container)
        assertEquals(Color(0xFF654321), spec.components.button.container)
    }

    @Test
    fun everySpacingTokenIsPositiveAndTouchTargetsAreAtLeast48dp() {
        for (spec in allSpecs()) with(spec.tokens) {
            val sizes = mapOf(
                "screenMargin" to screenMargin, "cardInset" to cardInset, "cardGap" to cardGap,
                "sectionGap" to sectionGap, "itemGap" to itemGap,
            )
            sizes.forEach { (name, v) -> assertPositive("${spec.label} $name", v) }
            assertTrue(cardGap < sectionGap, "${spec.label}: sections must be further apart than cards")
            assertTrue(touchTarget >= 48.dp, "${spec.label} touchTarget $touchTarget")
            listOf(success, statusOk, ongoing, onOngoing).forEach { assertTrue(it.isSpecified && it.alpha == 1f, spec.label) }
        }
    }

    @Test
    fun everyComponentColourIsSpecifiedAndTappableRowsAreAtLeast48dp() {
        for (spec in allSpecs()) with(spec.components) {
            colors().forEach { (name, c) -> assertTrue(c.isSpecified, "${spec.label} $name") }
            val heights = mapOf(
                "listItem" to listItem.minHeight, "button" to button.minHeight,
                "outlinedButton" to outlinedButton.minHeight, "topBar" to topBar.height,
            )
            heights.forEach { (name, h) -> assertTrue(h >= 48.dp, "${spec.label} $name $h") }
        }
    }

    @Test
    fun onlyNothingDrawsTheDotGridAndDotMatrixFigures() {
        for (spec in allSpecs()) {
            val nothing = spec.id == ThemeId.Nothing
            val grid = spec.tokens.backdrop
            assertEquals(nothing, grid is Backdrop.DotGrid, spec.label)
            if (grid is Backdrop.DotGrid) assertTrue(grid.dot > 0.dp && grid.dot < grid.pitch, spec.label)
            assertEquals(nothing, spec.tokens.figureStyle == FigureStyle.DotMatrix, spec.label)
            assertEquals(nothing, spec.components.navBar.marker != null, "the red marker is Nothing's only")
        }
    }

    @Test
    fun everyTypeStyleHasASizeAndTheThemeFonts() {
        for (spec in allSpecs()) for ((name, style) in spec.typography.slots()) {
            assertTrue(style.fontSize.isSpecified, "${spec.label} $name has no size")
            val expected: FontFamily? = when (spec.id) {
                ThemeId.Material -> style.fontFamily // Material's own type scale, whatever it sets
                ThemeId.Even -> testFonts.grotesk
                ThemeId.Nothing -> if (name.startsWith("display") || name.startsWith("headline")) testFonts.dotMatrix else testFonts.grotesk
            }
            assertEquals(expected, style.fontFamily, "${spec.label} $name")
        }
    }

    private fun assertRolesWithin(id: ThemeId, accents: Set<Color>) {
        for (dark in listOf(false, true)) {
            val spec = ThemeSpecs.build(id, dark, testFonts)
            val stray = spec.colors.slots().filterNot { (_, c) -> c.isGrey() || c in accents }
            assertTrue(stray.isEmpty(), "${spec.label} roles outside the palette (Material baseline?): $stray")
        }
    }

    private fun assertPositive(name: String, v: Dp) = assertTrue(v.isSpecified && v > 0.dp, "$name = $v")
}
