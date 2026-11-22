package net.prototux.nothingeven.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import net.prototux.nothingeven.ui.model.ThemeId

/** What Material's [ColorScheme] and [Typography] have no slot for. */
@Immutable
data class ThemeTokens(
    /** "Connected" and other good states. */
    val success: Color,
    /** Background of a card showing an ongoing action (Even: BC-Accent). */
    val ongoing: Color,
    val onOngoing: Color,
    /** Left/right margin of a screen. */
    val screenMargin: Dp,
    /** Padding inside a card. */
    val cardInset: Dp,
    /** Between cards of one subject. */
    val cardGap: Dp,
    /** Between sections of different subjects. */
    val sectionGap: Dp,
    /** Large figures (battery, clock): dot-matrix on the Nothing theme. */
    val figureFont: FontFamily,
)

/** One complete theme. The UI reads it through [LocalThemeSpec]; switching it is pure UI state. */
@Immutable
data class ThemeSpec(
    val id: ThemeId,
    val dark: Boolean,
    val colors: ColorScheme,
    val typography: Typography,
    val shapes: Shapes,
    val tokens: ThemeTokens,
)

/** The two OFL families the themes use (Doto, Hanken Grotesk), loaded once from compose resources. */
@Immutable
data class ThemeFonts(val dotMatrix: FontFamily, val grotesk: FontFamily)

val LocalThemeSpec = staticCompositionLocalOf<ThemeSpec> { error("No ThemeSpec: wrap the UI in AppTheme") }
