package net.prototux.nothingeven.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import net.prototux.nothingeven.ui.model.ThemeId

// Stand-ins for the resource fonts, which need a composition to load.
internal val testFonts = ThemeFonts(dotMatrix = FontFamily.Monospace, grotesk = FontFamily.SansSerif)

/** Every theme in light and dark, without a wallpaper scheme. */
internal fun allSpecs(): List<ThemeSpec> =
    ThemeId.entries.flatMap { id -> listOf(false, true).map { dark -> ThemeSpecs.build(id, dark, testFonts) } }

internal val ThemeSpec.label get() = "${id.name}/${if (dark) "dark" else "light"}"

/** WCAG 2.x contrast ratio, 1..21. */
internal fun contrast(a: Color, b: Color): Double {
    val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
    return (hi + 0.05) / (lo + 0.05)
}

internal fun Color.isGrey() = red == green && green == blue

/** Every colour role of Material 3 (compose material3 1.9), by name. */
internal fun ColorScheme.slots(): List<Pair<String, Color>> = listOf(
    "primary" to primary, "onPrimary" to onPrimary,
    "primaryContainer" to primaryContainer, "onPrimaryContainer" to onPrimaryContainer,
    "inversePrimary" to inversePrimary,
    "secondary" to secondary, "onSecondary" to onSecondary,
    "secondaryContainer" to secondaryContainer, "onSecondaryContainer" to onSecondaryContainer,
    "tertiary" to tertiary, "onTertiary" to onTertiary,
    "tertiaryContainer" to tertiaryContainer, "onTertiaryContainer" to onTertiaryContainer,
    "background" to background, "onBackground" to onBackground,
    "surface" to surface, "onSurface" to onSurface,
    "surfaceVariant" to surfaceVariant, "onSurfaceVariant" to onSurfaceVariant,
    "surfaceTint" to surfaceTint,
    "inverseSurface" to inverseSurface, "inverseOnSurface" to inverseOnSurface,
    "error" to error, "onError" to onError,
    "errorContainer" to errorContainer, "onErrorContainer" to onErrorContainer,
    "outline" to outline, "outlineVariant" to outlineVariant, "scrim" to scrim,
    "surfaceBright" to surfaceBright, "surfaceDim" to surfaceDim,
    "surfaceContainerLowest" to surfaceContainerLowest, "surfaceContainerLow" to surfaceContainerLow,
    "surfaceContainer" to surfaceContainer, "surfaceContainerHigh" to surfaceContainerHigh,
    "surfaceContainerHighest" to surfaceContainerHighest,
    "primaryFixed" to primaryFixed, "primaryFixedDim" to primaryFixedDim,
    "onPrimaryFixed" to onPrimaryFixed, "onPrimaryFixedVariant" to onPrimaryFixedVariant,
    "secondaryFixed" to secondaryFixed, "secondaryFixedDim" to secondaryFixedDim,
    "onSecondaryFixed" to onSecondaryFixed, "onSecondaryFixedVariant" to onSecondaryFixedVariant,
    "tertiaryFixed" to tertiaryFixed, "tertiaryFixedDim" to tertiaryFixedDim,
    "onTertiaryFixed" to onTertiaryFixed, "onTertiaryFixedVariant" to onTertiaryFixedVariant,
)

internal fun Typography.slots(): List<Pair<String, TextStyle>> = listOf(
    "displayLarge" to displayLarge, "displayMedium" to displayMedium, "displaySmall" to displaySmall,
    "headlineLarge" to headlineLarge, "headlineMedium" to headlineMedium, "headlineSmall" to headlineSmall,
    "titleLarge" to titleLarge, "titleMedium" to titleMedium, "titleSmall" to titleSmall,
    "bodyLarge" to bodyLarge, "bodyMedium" to bodyMedium, "bodySmall" to bodySmall,
    "labelLarge" to labelLarge, "labelMedium" to labelMedium, "labelSmall" to labelSmall,
)

/** The colours a theme's components draw with, by name (null borders and markers left out). */
internal fun ComponentStyles.colors(): List<Pair<String, Color>> = buildList {
    add("card.container" to card.container); add("card.content" to card.content)
    card.border?.let { add("card.border" to it) }
    add("listItem.container" to listItem.container); add("listItem.headline" to listItem.headline)
    add("listItem.supporting" to listItem.supporting); add("listItem.icon" to listItem.icon)
    add("switch.checkedThumb" to switch.checkedThumb); add("switch.checkedTrack" to switch.checkedTrack)
    add("switch.uncheckedThumb" to switch.uncheckedThumb); add("switch.uncheckedTrack" to switch.uncheckedTrack)
    add("switch.uncheckedBorder" to switch.uncheckedBorder)
    for ((name, b) in listOf("button" to button, "outlinedButton" to outlinedButton)) {
        add("$name.container" to b.container); add("$name.content" to b.content)
        b.border?.let { add("$name.border" to it) }
    }
    add("topBar.container" to topBar.container); add("topBar.title" to topBar.title); add("topBar.icon" to topBar.icon)
    add("navBar.container" to navBar.container); add("navBar.indicator" to navBar.indicator)
    add("navBar.selectedIcon" to navBar.selectedIcon); add("navBar.selectedLabel" to navBar.selectedLabel)
    add("navBar.unselected" to navBar.unselected)
    navBar.divider?.let { add("navBar.divider" to it) }
    navBar.marker?.let { add("navBar.marker" to it) }
}
