package net.prototux.nothingeven.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import net.prototux.nothingeven.ui.model.DarkMode
import net.prototux.nothingeven.ui.model.ThemeId
import net.prototux.nothingeven.ui.resources.Res
import net.prototux.nothingeven.ui.resources.doto
import net.prototux.nothingeven.ui.resources.hanken_grotesk
import org.jetbrains.compose.resources.Font

/** Provides [LocalThemeSpec] and the matching [MaterialTheme]. Recomposes the UI only; no app state changes. */
@Composable
fun AppTheme(theme: ThemeId, darkMode: DarkMode, dynamicColor: Boolean, content: @Composable () -> Unit) {
    val dark = when (darkMode) {
        DarkMode.System -> isSystemInDarkTheme()
        DarkMode.Light -> false
        DarkMode.Dark -> true
    }
    val fonts = themeFonts()
    val dynamic = if (theme == ThemeId.Material && dynamicColor) dynamicColorScheme(dark) else null
    val spec = remember(theme, dark, fonts, dynamic) { ThemeSpecs.build(theme, dark, fonts, dynamic) }
    SystemBarIcons(darkBackground = dark)
    CompositionLocalProvider(LocalThemeSpec provides spec) {
        MaterialTheme(colorScheme = spec.colors, typography = spec.typography, shapes = spec.shapes, content = content)
    }
}

/** Both files are variable fonts (wght 100-900); each [Font] picks its weight through the variation axis. */
@Composable
private fun themeFonts(): ThemeFonts {
    val dotMatrix = FontFamily(
        Font(Res.font.doto, FontWeight.Normal),
        Font(Res.font.doto, FontWeight.Bold),
    )
    val grotesk = FontFamily(
        Font(Res.font.hanken_grotesk, FontWeight.Light),
        Font(Res.font.hanken_grotesk, FontWeight.Normal),
        Font(Res.font.hanken_grotesk, FontWeight.Medium),
        Font(Res.font.hanken_grotesk, FontWeight.Bold),
    )
    return remember(dotMatrix, grotesk) { ThemeFonts(dotMatrix, grotesk) }
}

/** The wallpaper colour scheme where the platform has one (Android 12+), else null. */
@Composable
internal expect fun dynamicColorScheme(dark: Boolean): ColorScheme?

/** Whether [dynamicColorScheme] can return a scheme here; the Settings screen hides the toggle otherwise. */
internal expect val supportsDynamicColor: Boolean
