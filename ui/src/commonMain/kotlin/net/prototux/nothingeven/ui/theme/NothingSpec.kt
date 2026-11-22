package net.prototux.nothingeven.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.model.ThemeId

/**
 * Monochrome with one red accent; headings and figures in Doto (OFL dot-matrix font). Nothing's own
 * NDot font is never used. The red is an approximation of Nothing's brand red, not an official token.
 */
internal object NothingSpec {
    val RED = Color(0xFFD71921)

    fun build(dark: Boolean, fonts: ThemeFonts): ThemeSpec {
        val colors = if (dark) darkColors() else lightColors()
        return ThemeSpec(
            id = ThemeId.Nothing,
            dark = dark,
            colors = colors,
            typography = typography(fonts.dotMatrix),
            shapes = Shapes(
                extraSmall = RoundedCornerShape(8.dp),
                small = RoundedCornerShape(12.dp),
                medium = RoundedCornerShape(16.dp),
                large = RoundedCornerShape(24.dp),
                extraLarge = RoundedCornerShape(28.dp),
            ),
            tokens = ThemeTokens(
                // Monochrome: "connected" is plain text colour; only warnings and the accent are red.
                success = colors.onSurface,
                ongoing = RED,
                onOngoing = Color.White,
                screenMargin = 16.dp,
                cardInset = 16.dp,
                cardGap = 12.dp,
                sectionGap = 24.dp,
                figureFont = fonts.dotMatrix,
            ),
        )
    }

    private fun lightColors(): ColorScheme = lightColorScheme(
        primary = Color.Black, onPrimary = Color.White,
        primaryContainer = grey(0xE6), onPrimaryContainer = Color.Black,
        secondary = grey(0x5E), onSecondary = Color.White,
        // The selected navigation item and filter chips carry the accent.
        secondaryContainer = RED, onSecondaryContainer = Color.White,
        tertiary = RED, onTertiary = Color.White,
        tertiaryContainer = RED, onTertiaryContainer = Color.White,
        background = Color.White, onBackground = Color.Black,
        surface = Color.White, onSurface = grey(0x1B),
        surfaceVariant = grey(0xEC), onSurfaceVariant = grey(0x5E),
        surfaceContainerLowest = Color.White, surfaceContainerLow = grey(0xF7),
        surfaceContainer = grey(0xF2), surfaceContainerHigh = grey(0xEC), surfaceContainerHighest = grey(0xE6),
        surfaceBright = Color.White, surfaceDim = grey(0xDE),
        inverseSurface = grey(0x1B), inverseOnSurface = grey(0xF2), inversePrimary = Color.White,
        error = RED, onError = Color.White,
        outline = grey(0x8A), outlineVariant = grey(0xD0),
    )

    private fun darkColors(): ColorScheme = darkColorScheme(
        primary = Color.White, onPrimary = Color.Black,
        primaryContainer = grey(0x2A), onPrimaryContainer = Color.White,
        secondary = grey(0xA6), onSecondary = Color.Black,
        secondaryContainer = RED, onSecondaryContainer = Color.White,
        tertiary = RED, onTertiary = Color.White,
        tertiaryContainer = RED, onTertiaryContainer = Color.White,
        background = Color.Black, onBackground = Color.White,
        surface = Color.Black, onSurface = grey(0xF2),
        surfaceVariant = grey(0x1C), onSurfaceVariant = grey(0xA6),
        surfaceContainerLowest = Color.Black, surfaceContainerLow = grey(0x0D),
        surfaceContainer = grey(0x14), surfaceContainerHigh = grey(0x1C), surfaceContainerHighest = grey(0x24),
        surfaceBright = grey(0x2A), surfaceDim = Color.Black,
        inverseSurface = grey(0xF2), inverseOnSurface = grey(0x1B), inversePrimary = Color.Black,
        error = RED, onError = Color.White,
        outline = grey(0x75), outlineVariant = grey(0x33),
    )

    private fun grey(v: Int) = Color(red = v, green = v, blue = v)

    /** Doto for display, headline and large titles only: a dot-matrix face is hard to read at body sizes. */
    private fun typography(dots: FontFamily): Typography {
        val base = Typography()
        fun TextStyle.dotted() = copy(fontFamily = dots, fontWeight = FontWeight.Bold)
        return base.copy(
            displayLarge = base.displayLarge.dotted(),
            displayMedium = base.displayMedium.dotted(),
            displaySmall = base.displaySmall.dotted(),
            headlineLarge = base.headlineLarge.dotted(),
            headlineMedium = base.headlineMedium.dotted(),
            headlineSmall = base.headlineSmall.dotted(),
            titleLarge = base.titleLarge.dotted(),
        )
    }
}
