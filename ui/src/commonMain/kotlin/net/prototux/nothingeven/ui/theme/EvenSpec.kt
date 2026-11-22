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
 * Even-style: the tokens of v1 `assets/even-ui/app-guidelines.md` (Even OS 2.0 design language) with Hanken
 * Grotesk (OFL) standing in for FK Grotesk Neue, which is not free. No Even images or fonts are used.
 *
 * Deviations, all for WCAG AA (4.5:1 for text, 3:1 for controls): TC-2nd, TC-Red and TC-Green are too light
 * as text on BC-1st/BC-3rd (3.7, 2.9 and 2.5:1), so text uses the darker [Aa] tones; the guideline values stay
 * for fills and outlines. The unselected toggle gets a grey thumb and an outline, which the white-on-BC-4th
 * original lacks (1.3:1). The guidelines define no dark mode; the dark scheme is our own inversion, where the
 * guideline red and green pass as they are. Corner smoothing (60 %) is not drawn.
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

    /** Text tones that keep 4.5:1 on BC-1st, BC-2nd and BC-3rd (light mode only). */
    object Aa {
        val TC_2ND = Color(0xFF666666)
        val TC_RED = Color(0xFFD70015)
        val TC_GREEN = Color(0xFF1E7B34)
    }

    /** Our dark inversion: page, card and raised layers, primary and secondary text. */
    private object Dark {
        val PAGE = Color(0xFF121212)
        val CARD = Color(0xFF1E1E1E)
        val RAISED = Color(0xFF2E2E2E)
        val VARIANT = Color(0xFF262626)
        val TEXT = Tokens.BC_3RD
        val TEXT_2ND = Color(0xFF9A9A9A)
        val ERROR_CONTAINER = Color(0xFF1A1A1A)
    }

    /** The guidelines have no error container; a grey between BC-2nd and BC-3rd that no surface uses. */
    private val ERROR_CONTAINER = Color(0xFFF2F2F2)

    fun build(dark: Boolean, fonts: ThemeFonts): ThemeSpec {
        val colors = if (dark) darkColors() else lightColors()
        // "Default card radius: 6px"; extraSmall is the 4 px offset radius (6 px - 2 px offset).
        val shapes = Shapes(
            extraSmall = RoundedCornerShape(4.dp),
            small = RoundedCornerShape(6.dp),
            medium = RoundedCornerShape(6.dp),
            large = RoundedCornerShape(6.dp),
            extraLarge = RoundedCornerShape(6.dp),
        )
        return ThemeSpec(
            id = ThemeId.Even,
            dark = dark,
            colors = colors,
            typography = typography(fonts.grotesk),
            shapes = shapes,
            tokens = ThemeTokens(
                success = if (dark) Tokens.TC_GREEN else Aa.TC_GREEN,
                statusOk = if (dark) Tokens.TC_GREEN else Aa.TC_GREEN,
                ongoing = Tokens.BC_ACCENT,
                onOngoing = Tokens.TC_1ST,
                screenMargin = 12.dp,
                cardInset = 16.dp,
                cardGap = 12.dp,
                sectionGap = 24.dp,
                itemGap = 6.dp,
                touchTarget = MIN_TOUCH_TARGET,
                figureFont = fonts.grotesk,
                figureStyle = FigureStyle.Font,
                backdrop = Backdrop.Plain,
            ),
            components = components(colors, shapes),
        )
    }

    /**
     * White cards on the BC-3rd page; highlighted button BC-Highlight, standard button BC-1st; header bar 60 px;
     * the tab bar has no pill, the selected tab is TC-1st and the others TC-2nd.
     */
    private fun components(c: ColorScheme, shapes: Shapes): ComponentStyles = materialComponents(c, shapes).copy(
        card = CardStyle(c.surfaceContainer, c.onSurface, border = null, shapes.medium),
        listItem = ListItemStyle(c.surfaceContainer, c.onSurface, c.onSurfaceVariant, c.onSurfaceVariant, 52.dp),
        switch = SwitchStyle(
            checkedThumb = c.onPrimary, checkedTrack = c.primary,
            uncheckedThumb = c.onSurfaceVariant, uncheckedTrack = c.primaryContainer, uncheckedBorder = c.outline,
        ),
        button = ButtonStyle(c.primary, c.onPrimary, border = null, shapes.small, MIN_TOUCH_TARGET),
        outlinedButton = ButtonStyle(c.surfaceContainer, c.onSurface, c.outlineVariant, shapes.small, MIN_TOUCH_TARGET),
        topBar = TopBarStyle(c.background, c.onSurface, c.onSurface, 60.dp),
        navBar = NavBarStyle(
            container = c.surfaceContainer, indicator = c.surfaceContainer,
            selectedIcon = c.onSurface, selectedLabel = c.onSurface, unselected = c.onSurfaceVariant,
            divider = c.outlineVariant, marker = null,
        ),
    )

    private fun lightColors(): ColorScheme = with(Tokens) {
        lightColorScheme(
            primary = BC_HIGHLIGHT, onPrimary = BC_1ST,
            primaryContainer = BC_4TH, onPrimaryContainer = TC_1ST,
            inversePrimary = BC_3RD,
            secondary = Aa.TC_2ND, onSecondary = BC_1ST,
            // Selection is grey; BC-Accent is kept for ongoing actions.
            secondaryContainer = BC_4TH, onSecondaryContainer = TC_1ST,
            tertiary = Aa.TC_GREEN, onTertiary = BC_1ST,
            tertiaryContainer = BC_ACCENT, onTertiaryContainer = TC_1ST,
            background = BC_3RD, onBackground = TC_1ST,
            surface = BC_3RD, onSurface = TC_1ST,
            surfaceVariant = BC_2ND, onSurfaceVariant = Aa.TC_2ND,
            surfaceTint = TC_1ST,
            inverseSurface = TC_1ST, inverseOnSurface = BC_3RD,
            error = Aa.TC_RED, onError = BC_1ST,
            // Not a surface colour: Material picks a surface's text by its colour, and a shared one turned it red.
            errorContainer = ERROR_CONTAINER, onErrorContainer = Aa.TC_RED,
            outline = TC_2ND, outlineVariant = BC_4TH,
            scrim = Color.Black,
            // Cards are BC-1st (white) on the BC-3rd page.
            surfaceBright = BC_1ST, surfaceDim = BC_4TH,
            surfaceContainerLowest = BC_1ST, surfaceContainerLow = BC_1ST,
            surfaceContainer = BC_1ST, surfaceContainerHigh = BC_1ST, surfaceContainerHighest = BC_1ST,
            primaryFixed = FIXED.primary, primaryFixedDim = FIXED.primaryDim,
            onPrimaryFixed = TC_1ST, onPrimaryFixedVariant = Aa.TC_2ND,
            secondaryFixed = BC_2ND, secondaryFixedDim = BC_4TH,
            onSecondaryFixed = TC_1ST, onSecondaryFixedVariant = Aa.TC_2ND,
            tertiaryFixed = BC_ACCENT, tertiaryFixedDim = BC_ACCENT,
            onTertiaryFixed = TC_1ST, onTertiaryFixedVariant = TC_1ST,
        )
    }

    /** Our inversion of the light tokens; the accent and status colours stay. */
    private fun darkColors(): ColorScheme = with(Tokens) {
        darkColorScheme(
            primary = Dark.TEXT, onPrimary = TC_1ST,
            primaryContainer = Dark.RAISED, onPrimaryContainer = Dark.TEXT,
            inversePrimary = TC_1ST,
            secondary = Dark.TEXT_2ND, onSecondary = TC_1ST,
            secondaryContainer = Dark.RAISED, onSecondaryContainer = Dark.TEXT,
            tertiary = TC_GREEN, onTertiary = Dark.PAGE,
            tertiaryContainer = BC_ACCENT, onTertiaryContainer = TC_1ST,
            background = Dark.PAGE, onBackground = Dark.TEXT,
            surface = Dark.PAGE, onSurface = Dark.TEXT,
            surfaceVariant = Dark.VARIANT, onSurfaceVariant = Dark.TEXT_2ND,
            surfaceTint = Dark.TEXT,
            inverseSurface = Dark.TEXT, inverseOnSurface = TC_1ST,
            // White on TC-Red is 3.4:1; TC-1st on it is 4.6:1.
            error = TC_RED, onError = TC_1ST,
            // Not a surface colour (see the light scheme).
            errorContainer = Dark.ERROR_CONTAINER, onErrorContainer = TC_RED,
            outline = Dark.TEXT_2ND, outlineVariant = Dark.RAISED,
            scrim = Color.Black,
            surfaceBright = Dark.RAISED, surfaceDim = Dark.PAGE,
            surfaceContainerLowest = Dark.CARD, surfaceContainerLow = Dark.CARD,
            surfaceContainer = Dark.CARD, surfaceContainerHigh = Dark.CARD, surfaceContainerHighest = Dark.CARD,
            primaryFixed = FIXED.primary, primaryFixedDim = FIXED.primaryDim,
            onPrimaryFixed = TC_1ST, onPrimaryFixedVariant = Aa.TC_2ND,
            secondaryFixed = BC_2ND, secondaryFixedDim = BC_4TH,
            onSecondaryFixed = TC_1ST, onSecondaryFixedVariant = Aa.TC_2ND,
            tertiaryFixed = BC_ACCENT, tertiaryFixedDim = BC_ACCENT,
            onTertiaryFixed = TC_1ST, onTertiaryFixedVariant = TC_1ST,
        )
    }

    /** Material's "fixed" roles stay the same in light and dark. */
    private object FIXED {
        val primary = Tokens.BC_4TH
        val primaryDim = Color(0xFFD6D6D6)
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
