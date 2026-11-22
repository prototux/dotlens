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
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import net.prototux.nothingeven.ui.model.ThemeId

/**
 * Even-style placeholder: the light tokens of v1 `assets/even-ui/app-guidelines.md` (Even OS 2.0 design
 * language) with Hanken Grotesk (OFL) standing in for FK Grotesk Neue, which is not free. The guidelines
 * define no dark mode; the dark scheme here is our own inversion. Corner smoothing (60 %) is not drawn.
 */
internal object EvenSpec {
    /** Token names as in app-guidelines.md (TC = text, BC = background). */
    object Tokens {
        val TC_1ST = Color(0xFF232323)
        val TC_2ND = Color(0xFF7B7B7B)
        val TC_RED = Color(0xFFFF453A)
        val TC_GREEN = Color(0xFF4BB956)
        val BC_HIGHLIGHT = Color(0xFF232323)
        val BC_1ST = Color(0xFFFFFFFF)
        val BC_2ND = Color(0xFFF6F6F6)
        val BC_3RD = Color(0xFFEEEEEE)
        val BC_4TH = Color(0xFFE4E4E4)
        val BC_ACCENT = Color(0xFFFEF991)
    }

    fun build(dark: Boolean, fonts: ThemeFonts): ThemeSpec = ThemeSpec(
        id = ThemeId.Even,
        dark = dark,
        colors = if (dark) darkColors() else lightColors(),
        typography = typography(fonts.grotesk),
        // "Default card radius: 6px"; extraSmall is the 4 px offset radius (6 px - 2 px offset).
        shapes = Shapes(
            extraSmall = RoundedCornerShape(4.dp),
            small = RoundedCornerShape(6.dp),
            medium = RoundedCornerShape(6.dp),
            large = RoundedCornerShape(6.dp),
            extraLarge = RoundedCornerShape(6.dp),
        ),
        tokens = ThemeTokens(
            success = Tokens.TC_GREEN,
            ongoing = Tokens.BC_ACCENT,
            onOngoing = Tokens.TC_1ST,
            screenMargin = 12.dp,
            cardInset = 16.dp,
            cardGap = 12.dp,
            sectionGap = 24.dp,
            figureFont = fonts.grotesk,
        ),
    )

    private fun lightColors(): ColorScheme = with(Tokens) {
        lightColorScheme(
            primary = BC_HIGHLIGHT, onPrimary = BC_1ST,
            primaryContainer = BC_4TH, onPrimaryContainer = TC_1ST,
            secondary = TC_2ND, onSecondary = BC_1ST,
            secondaryContainer = BC_ACCENT, onSecondaryContainer = TC_1ST,
            tertiary = TC_GREEN, onTertiary = BC_1ST,
            tertiaryContainer = BC_ACCENT, onTertiaryContainer = TC_1ST,
            background = BC_3RD, onBackground = TC_1ST,
            surface = BC_3RD, onSurface = TC_1ST,
            surfaceVariant = BC_2ND, onSurfaceVariant = TC_2ND,
            // Cards are BC-1st (white) on the BC-3rd page.
            surfaceContainerLowest = BC_1ST, surfaceContainerLow = BC_1ST,
            surfaceContainer = BC_1ST, surfaceContainerHigh = BC_1ST, surfaceContainerHighest = BC_1ST,
            surfaceBright = BC_1ST, surfaceDim = BC_4TH,
            error = TC_RED, onError = BC_1ST,
            outline = TC_2ND, outlineVariant = BC_4TH,
        )
    }

    /** Our inversion of the light tokens; the accent and status colours stay. */
    private fun darkColors(): ColorScheme = with(Tokens) {
        val page = Color(0xFF121212)
        val card = Color(0xFF1E1E1E)
        val text = BC_3RD
        darkColorScheme(
            primary = text, onPrimary = TC_1ST,
            primaryContainer = Color(0xFF2E2E2E), onPrimaryContainer = text,
            secondary = Color(0xFF9A9A9A), onSecondary = TC_1ST,
            secondaryContainer = BC_ACCENT, onSecondaryContainer = TC_1ST,
            tertiary = TC_GREEN, onTertiary = TC_1ST,
            tertiaryContainer = BC_ACCENT, onTertiaryContainer = TC_1ST,
            background = page, onBackground = text,
            surface = page, onSurface = text,
            surfaceVariant = Color(0xFF262626), onSurfaceVariant = Color(0xFF9A9A9A),
            surfaceContainerLowest = card, surfaceContainerLow = card,
            surfaceContainer = card, surfaceContainerHigh = card, surfaceContainerHighest = card,
            surfaceBright = Color(0xFF2E2E2E), surfaceDim = page,
            error = TC_RED, onError = BC_1ST,
            outline = Color(0xFF9A9A9A), outlineVariant = Color(0xFF2E2E2E),
        )
    }

    /**
     * "Common Rule - English": titles Regular (400), bodies Light (300); letter spacing is given in px at
     * each size and converted to em here (-0.72 px at 24 = -0.03 em; -0.17 px at 17 = -0.01 em).
     */
    private fun typography(font: FontFamily): Typography {
        fun style(size: Int, weight: FontWeight, spacingEm: Double) =
            TextStyle(fontFamily = font, fontSize = size.sp, fontWeight = weight, letterSpacing = spacingEm.em)
        val veryLargeTitle = style(24, FontWeight.Normal, -0.03)
        val largeTitle = style(20, FontWeight.Normal, -0.03)
        val mediumTitle = style(17, FontWeight.Normal, -0.01)
        val mediumBody = style(17, FontWeight.Light, -0.01)
        val normalTitle = style(15, FontWeight.Normal, -0.01)
        val normalBody = style(15, FontWeight.Light, -0.01)
        val subtitle = style(13, FontWeight.Normal, -0.01)
        val detail = style(11, FontWeight.Normal, -0.01)
        return Typography(
            // The guidelines stop at 24 px; larger Material slots keep the font at Material sizes.
            displayLarge = Typography().displayLarge.copy(fontFamily = font),
            displayMedium = Typography().displayMedium.copy(fontFamily = font),
            displaySmall = Typography().displaySmall.copy(fontFamily = font),
            headlineLarge = veryLargeTitle.copy(fontSize = 28.sp),
            headlineMedium = veryLargeTitle,
            headlineSmall = veryLargeTitle,
            titleLarge = largeTitle,
            titleMedium = mediumTitle,
            titleSmall = normalTitle,
            bodyLarge = mediumBody,
            bodyMedium = normalBody,
            bodySmall = subtitle.copy(fontWeight = FontWeight.Light),
            labelLarge = normalTitle,
            labelMedium = subtitle,
            labelSmall = detail,
        )
    }
}
