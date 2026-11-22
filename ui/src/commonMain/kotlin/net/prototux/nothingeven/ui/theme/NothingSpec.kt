package net.prototux.nothingeven.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import net.prototux.nothingeven.ui.model.ThemeId

/**
 * Monochrome with one red accent; display and headline type in Doto (OFL dot-matrix font), everything else in
 * Hanken Grotesk (OFL). Nothing's own NDot font is never used. The red is an approximation of Nothing's
 * brand red, not an official token, darkened to keep 4.5:1 as text on every light surface; on dark surfaces
 * red text uses a lighter tone of the same hue ([RED_ON_DARK]), red fills keep [RED] with white text.
 *
 * Red is for warnings, an ongoing action and the selected-item marker only; selection itself is monochrome.
 */
internal object NothingSpec {
    val RED = Color(0xFFC8161D)
    val RED_ON_DARK = Color(0xFFFF4D45)

    /** Status-dot greens: 4.9:1 on the lightest grey card, 6.7:1 on the darkest. */
    val GREEN = Color(0xFF187030)
    val GREEN_ON_DARK = Color(0xFF45C163)

    fun build(dark: Boolean, fonts: ThemeFonts): ThemeSpec {
        val colors = if (dark) darkColors() else lightColors()
        val shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(24.dp),
            extraLarge = RoundedCornerShape(28.dp),
        )
        return ThemeSpec(
            id = ThemeId.Nothing,
            dark = dark,
            colors = colors,
            typography = typography(fonts),
            shapes = shapes,
            tokens = ThemeTokens(
                // Monochrome: "connected" is plain text colour; only warnings and the accent are red.
                success = colors.onSurface,
                // The one green: a status dot only, never text (Nothing stays monochrome otherwise).
                statusOk = if (dark) GREEN_ON_DARK else GREEN,
                ongoing = RED,
                onOngoing = Color.White,
                // Generous spacing: wider margins and gaps than Material.
                screenMargin = 20.dp,
                cardInset = 20.dp,
                cardGap = 16.dp,
                sectionGap = 32.dp,
                itemGap = 12.dp,
                touchTarget = MIN_TOUCH_TARGET,
                figureFont = fonts.dotMatrix,
                figureStyle = FigureStyle.DotMatrix,
                backdrop = Backdrop.DotGrid(color = if (dark) grey(0x1F) else grey(0xE0), pitch = 16.dp, dot = 2.dp),
            ),
            components = components(colors, shapes),
        )
    }

    /** Flat outlined cards on the page colour, an inverted pill for the selected tab, a red marker under it. */
    private fun components(c: ColorScheme, shapes: Shapes): ComponentStyles = materialComponents(c, shapes).copy(
        card = CardStyle(c.surfaceContainer, c.onSurface, border = c.outlineVariant, shapes.medium),
        listItem = ListItemStyle(c.surfaceContainer, c.onSurface, c.onSurfaceVariant, c.onSurfaceVariant, 56.dp),
        outlinedButton = ButtonStyle(Color.Transparent, c.onSurface, c.outline, CircleShape, MIN_TOUCH_TARGET),
        topBar = TopBarStyle(c.background, c.onSurface, c.onSurface, 64.dp),
        navBar = NavBarStyle(
            container = c.background, indicator = c.primary,
            selectedIcon = c.onPrimary, selectedLabel = c.onSurface, unselected = c.onSurfaceVariant,
            divider = c.outlineVariant, marker = c.tertiary,
        ),
    )

    private fun lightColors(): ColorScheme = lightColorScheme(
        primary = Color.Black, onPrimary = Color.White,
        primaryContainer = grey(0xE6), onPrimaryContainer = Color.Black,
        inversePrimary = Color.White,
        secondary = grey(0x5E), onSecondary = Color.White,
        secondaryContainer = grey(0xE6), onSecondaryContainer = grey(0x1B),
        tertiary = RED, onTertiary = Color.White,
        tertiaryContainer = RED, onTertiaryContainer = Color.White,
        background = Color.White, onBackground = Color.Black,
        surface = Color.White, onSurface = grey(0x1B),
        surfaceVariant = grey(0xEC), onSurfaceVariant = grey(0x5E),
        surfaceTint = Color.Black,
        inverseSurface = grey(0x1B), inverseOnSurface = grey(0xF2),
        error = RED, onError = Color.White,
        // A grey no surface uses: Material picks a surface's text by its colour, and a shared one turned it red.
        errorContainer = grey(0xF0), onErrorContainer = RED,
        outline = grey(0x80), outlineVariant = grey(0xD0),
        scrim = Color.Black,
        surfaceBright = Color.White, surfaceDim = grey(0xDE),
        surfaceContainerLowest = Color.White, surfaceContainerLow = grey(0xF7),
        surfaceContainer = grey(0xF2), surfaceContainerHigh = grey(0xEC), surfaceContainerHighest = grey(0xE6),
        primaryFixed = FIXED.primary, primaryFixedDim = FIXED.primaryDim,
        onPrimaryFixed = FIXED.onPrimary, onPrimaryFixedVariant = FIXED.onPrimaryVariant,
        secondaryFixed = FIXED.secondary, secondaryFixedDim = FIXED.secondaryDim,
        onSecondaryFixed = FIXED.onSecondary, onSecondaryFixedVariant = FIXED.onSecondaryVariant,
        tertiaryFixed = RED, tertiaryFixedDim = RED, onTertiaryFixed = Color.White, onTertiaryFixedVariant = Color.White,
    )

    private fun darkColors(): ColorScheme = darkColorScheme(
        primary = Color.White, onPrimary = Color.Black,
        primaryContainer = grey(0x2A), onPrimaryContainer = Color.White,
        inversePrimary = Color.Black,
        secondary = grey(0xA6), onSecondary = Color.Black,
        secondaryContainer = grey(0x2A), onSecondaryContainer = grey(0xF2),
        tertiary = RED_ON_DARK, onTertiary = Color.Black,
        tertiaryContainer = RED, onTertiaryContainer = Color.White,
        background = Color.Black, onBackground = Color.White,
        surface = Color.Black, onSurface = grey(0xF2),
        surfaceVariant = grey(0x1C), onSurfaceVariant = grey(0xA6),
        surfaceTint = Color.White,
        inverseSurface = grey(0xF2), inverseOnSurface = grey(0x1B),
        error = RED_ON_DARK, onError = Color.Black,
        // A grey no surface uses (see the light scheme).
        errorContainer = grey(0x1A), onErrorContainer = RED_ON_DARK,
        outline = grey(0x75), outlineVariant = grey(0x33),
        scrim = Color.Black,
        surfaceBright = grey(0x2A), surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black, surfaceContainerLow = grey(0x0D),
        surfaceContainer = grey(0x14), surfaceContainerHigh = grey(0x1C), surfaceContainerHighest = grey(0x24),
        primaryFixed = FIXED.primary, primaryFixedDim = FIXED.primaryDim,
        onPrimaryFixed = FIXED.onPrimary, onPrimaryFixedVariant = FIXED.onPrimaryVariant,
        secondaryFixed = FIXED.secondary, secondaryFixedDim = FIXED.secondaryDim,
        onSecondaryFixed = FIXED.onSecondary, onSecondaryFixedVariant = FIXED.onSecondaryVariant,
        tertiaryFixed = RED, tertiaryFixedDim = RED, onTertiaryFixed = Color.White, onTertiaryFixedVariant = Color.White,
    )

    /** Material's "fixed" roles stay the same in light and dark. */
    private object FIXED {
        val primary = grey(0xE6)
        val primaryDim = grey(0xD0)
        val onPrimary = Color.Black
        val onPrimaryVariant = grey(0x33)
        val secondary = grey(0xEC)
        val secondaryDim = grey(0xD0)
        val onSecondary = grey(0x1B)
        val onSecondaryVariant = grey(0x44)
    }

    private fun grey(v: Int) = Color(red = v, green = v, blue = v)

    /**
     * Doto for display and headline sizes only: a dot-matrix face is hard to read at title and body sizes.
     * Labels get wider tracking, a nod to Nothing's technical captions.
     */
    private fun typography(fonts: ThemeFonts): Typography {
        val base = Typography()
        fun TextStyle.sans() = copy(fontFamily = fonts.grotesk)
        fun TextStyle.dotted() = copy(fontFamily = fonts.dotMatrix, fontWeight = FontWeight.Bold)
        return Typography(
            displayLarge = base.displayLarge.dotted(),
            displayMedium = base.displayMedium.dotted(),
            displaySmall = base.displaySmall.dotted(),
            headlineLarge = base.headlineLarge.dotted(),
            headlineMedium = base.headlineMedium.dotted(),
            headlineSmall = base.headlineSmall.dotted(),
            titleLarge = base.titleLarge.sans(),
            titleMedium = base.titleMedium.sans(),
            titleSmall = base.titleSmall.sans(),
            bodyLarge = base.bodyLarge.sans(),
            bodyMedium = base.bodyMedium.sans(),
            bodySmall = base.bodySmall.sans(),
            labelLarge = base.labelLarge.sans(),
            labelMedium = base.labelMedium.sans().copy(letterSpacing = 0.08.em),
            labelSmall = base.labelSmall.sans().copy(letterSpacing = 0.08.em),
        )
    }
}
