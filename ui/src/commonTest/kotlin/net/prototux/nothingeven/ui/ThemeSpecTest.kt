package net.prototux.nothingeven.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.prototux.nothingeven.ui.model.ThemeId
import net.prototux.nothingeven.ui.theme.ThemeFonts
import net.prototux.nothingeven.ui.theme.ThemeSpecs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThemeSpecTest {
    // Stand-ins for the resource fonts, which need a composition to load.
    private val fonts = ThemeFonts(dotMatrix = FontFamily.Monospace, grotesk = FontFamily.SansSerif)

    @Test
    fun everyThemeBuildsInLightAndDark() {
        for (id in ThemeId.entries) for (dark in listOf(false, true)) {
            val spec = ThemeSpecs.build(id, dark, fonts)
            assertEquals(id, spec.id)
            assertEquals(dark, spec.dark)
        }
    }

    @Test
    fun nothingIsMonochromeApartFromTheRedAccent() {
        for (dark in listOf(false, true)) {
            val c = ThemeSpecs.build(ThemeId.Nothing, dark, fonts).colors
            neutralSlots(c).forEach { (name, color) -> assertTrue(color.isGrey(), "$name is not grey: $color") }
            assertEquals(c.error, c.tertiary, "the one accent is the warning red")
            assertTrue(!c.tertiary.isGrey())
        }
    }

    @Test
    fun nothingUsesTheDotMatrixFontForHeadingsOnly() {
        val t = ThemeSpecs.build(ThemeId.Nothing, false, fonts).typography
        assertEquals(FontFamily.Monospace, t.headlineSmall.fontFamily)
        assertEquals(FontFamily.SansSerif, t.titleLarge.fontFamily)
        assertTrue(t.bodyMedium.fontFamily != FontFamily.Monospace)
    }

    @Test
    fun evenFollowsTheGuidelineTokens() {
        val spec = ThemeSpecs.build(ThemeId.Even, false, fonts)
        assertEquals(Color(0xFFEEEEEE), spec.colors.background, "BC-3rd page")
        assertEquals(Color(0xFFFFFFFF), spec.colors.surfaceContainerHighest, "BC-1st cards")
        assertEquals(Color(0xFF232323), spec.colors.onSurface, "TC-1st")
        assertEquals(Color(0xFF666666), spec.colors.onSurfaceVariant, "TC-2nd, AA tone")
        assertEquals(Color(0xFF1E7B34), spec.tokens.success, "TC-Green, AA tone")
        assertEquals(Color(0xFFFEF991), spec.tokens.ongoing, "BC-Accent")
        assertEquals(Color(0xFFD70015), spec.colors.error, "TC-Red, AA tone")
        assertEquals(12.dp, spec.tokens.screenMargin)
        assertEquals(16.dp, spec.tokens.cardInset)
        assertEquals(15.sp, spec.typography.bodyMedium.fontSize)
        assertEquals(FontFamily.SansSerif, spec.typography.bodyMedium.fontFamily)
    }

    @Test
    fun materialUsesTheDynamicSchemeWhenGiven() {
        val wallpaper = ThemeSpecs.build(ThemeId.Material, false, fonts).colors.copy(primary = Color(0xFF123456))
        assertEquals(Color(0xFF123456), ThemeSpecs.build(ThemeId.Material, false, fonts, wallpaper).colors.primary)
        val ignored = ThemeSpecs.build(ThemeId.Nothing, false, fonts, wallpaper).colors.primary
        assertTrue(ignored.isGrey(), "only the Material theme follows the wallpaper")
    }

    private fun neutralSlots(c: ColorScheme) = listOf(
        "primary" to c.primary, "onPrimary" to c.onPrimary, "secondary" to c.secondary,
        "background" to c.background, "onBackground" to c.onBackground, "surface" to c.surface,
        "onSurface" to c.onSurface, "surfaceVariant" to c.surfaceVariant, "onSurfaceVariant" to c.onSurfaceVariant,
        "surfaceContainer" to c.surfaceContainer, "surfaceContainerHighest" to c.surfaceContainerHighest,
        "outline" to c.outline, "outlineVariant" to c.outlineVariant,
    )

    private fun Color.isGrey() = red == green && green == blue
}
