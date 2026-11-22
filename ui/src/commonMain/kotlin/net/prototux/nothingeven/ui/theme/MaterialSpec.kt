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

/** Stock Material 3, with the wallpaper scheme when the platform offers one. */
internal object MaterialSpec {
    fun build(dark: Boolean, dynamic: ColorScheme?): ThemeSpec {
        val colors = dynamic ?: if (dark) darkColorScheme() else lightColorScheme()
        return ThemeSpec(
            id = ThemeId.Material,
            dark = dark,
            colors = colors,
            typography = Typography(),
            shapes = Shapes(),
            tokens = ThemeTokens(
                success = if (dark) Color(0xFF81C784) else Color(0xFF2E7D32),
                ongoing = colors.tertiaryContainer,
                onOngoing = colors.onTertiaryContainer,
                screenMargin = 16.dp,
                cardInset = 16.dp,
                cardGap = 12.dp,
                sectionGap = 24.dp,
                figureFont = FontFamily.Default,
            ),
        )
    }
}
