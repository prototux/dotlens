package net.prototux.nothingeven.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.model.ThemeId

/** What Material's [ColorScheme] and [Typography] have no slot for. */
@Immutable
data class ThemeTokens(
    /** "Connected" and other good states, as text. */
    val success: Color,
    /**
     * A small "working" status dot (a passed provider test). Green in every theme, also where [success] text is
     * monochrome, so the dot reads as a state and not as text; it keeps 4.5:1 on every surface like text.
     */
    val statusOk: Color,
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
    /** Between separated rows inside one card. */
    val itemGap: Dp,
    /** Smallest touch target of anything tappable. */
    val touchTarget: Dp,
    /** Large figures (battery, clock) when [figureStyle] is [FigureStyle.Font]. */
    val figureFont: FontFamily,
    val figureStyle: FigureStyle,
    /** What is drawn behind the screens. */
    val backdrop: Backdrop,
)

/** How [Figure] draws large numbers. */
enum class FigureStyle { Font, DotMatrix }

sealed interface Backdrop {
    data object Plain : Backdrop

    /** Nothing's dot-grid motif: dots of [dot] diameter every [pitch], in [color] (keep it faint). */
    @Immutable
    data class DotGrid(val color: Color, val pitch: Dp, val dot: Dp) : Backdrop
}

/** One complete theme. The UI reads it through [LocalThemeSpec]; switching it is pure UI state. */
@Immutable
data class ThemeSpec(
    val id: ThemeId,
    val dark: Boolean,
    val colors: ColorScheme,
    val typography: Typography,
    val shapes: Shapes,
    val tokens: ThemeTokens,
    val components: ComponentStyles,
)

/** The two OFL families the themes use (Doto, Hanken Grotesk), loaded once from compose resources. */
@Immutable
data class ThemeFonts(val dotMatrix: FontFamily, val grotesk: FontFamily)

/** WCAG 2.5.5 / Material minimum; every theme uses at least this. */
internal val MIN_TOUCH_TARGET = 48.dp

val LocalThemeSpec = staticCompositionLocalOf<ThemeSpec> { error("No ThemeSpec: wrap the UI in AppTheme") }
