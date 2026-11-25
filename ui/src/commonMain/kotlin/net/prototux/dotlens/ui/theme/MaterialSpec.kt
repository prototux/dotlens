package net.prototux.nothingeven.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.model.ThemeId

/**
 * Stock Material 3: the wallpaper scheme when the platform gives one (Android 12+), else Material's baseline
 * palette. The success greens are Material's green 900 / 300, the darkest and lightest that keep 4.5:1 on
 * every baseline surface.
 */
internal object MaterialSpec {
    private val SUCCESS_LIGHT = Color(0xFF1B5E20)
    private val SUCCESS_DARK = Color(0xFF81C784)

    fun build(dark: Boolean, dynamic: ColorScheme?): ThemeSpec {
        val colors = dynamic ?: if (dark) darkColorScheme() else lightColorScheme()
        val shapes = Shapes()
        return ThemeSpec(
            id = ThemeId.Material,
            dark = dark,
            colors = colors,
            typography = Typography(),
            shapes = shapes,
            tokens = ThemeTokens(
                success = if (dark) SUCCESS_DARK else SUCCESS_LIGHT,
                statusOk = if (dark) SUCCESS_DARK else SUCCESS_LIGHT,
                ongoing = colors.tertiaryContainer,
                onOngoing = colors.onTertiaryContainer,
                screenMargin = 16.dp,
                cardInset = 16.dp,
                cardGap = 12.dp,
                sectionGap = 24.dp,
                itemGap = 8.dp,
                touchTarget = MIN_TOUCH_TARGET,
                figureFont = FontFamily.Default,
                figureStyle = FigureStyle.Font,
                backdrop = Backdrop.Plain,
            ),
            components = materialComponents(colors, shapes),
        )
    }
}
