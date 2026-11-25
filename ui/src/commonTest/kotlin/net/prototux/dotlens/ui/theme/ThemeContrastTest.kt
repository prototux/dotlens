package net.prototux.nothingeven.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * WCAG 2.1 AA in every theme, light and dark: 4.5:1 for text (1.4.3), 3:1 for icons, outlines and the
 * parts of a control that show its state (1.4.11). The wallpaper scheme is Android's and is not checked.
 */
class ThemeContrastTest {
    private val failures = mutableListOf<String>()

    @Test
    fun textAndControlsMeetWcagAaOnEverySurface() {
        for (spec in allSpecs()) check(spec)
        assertTrue(failures.isEmpty(), "below WCAG AA:\n" + failures.joinToString("\n"))
    }

    private fun check(spec: ThemeSpec) {
        val c = spec.colors
        val k = spec.components
        val t = spec.tokens
        fun text(name: String, fg: Color, bg: Color) = assertRatio(spec, name, fg, bg, TEXT)
        fun ui(name: String, fg: Color, bg: Color) = assertRatio(spec, name, fg, bg, NON_TEXT)

        val surfaces = listOf(
            "background" to c.background, "surface" to c.surface,
            "surfaceContainerLowest" to c.surfaceContainerLowest, "surfaceContainerLow" to c.surfaceContainerLow,
            "surfaceContainer" to c.surfaceContainer, "surfaceContainerHigh" to c.surfaceContainerHigh,
            "surfaceContainerHighest" to c.surfaceContainerHighest, "card" to k.card.container,
        )
        for ((s, bg) in surfaces) {
            text("onSurface on $s", c.onSurface, bg)
            text("onSurfaceVariant on $s", c.onSurfaceVariant, bg)
            text("primary on $s", c.primary, bg)
            text("error on $s", c.error, bg)
            text("success on $s", t.success, bg)
            text("status dot on $s", t.statusOk, bg)
            ui("outline on $s", c.outline, bg)
        }
        text("onBackground", c.onBackground, c.background)
        text("onSurfaceVariant on surfaceVariant", c.onSurfaceVariant, c.surfaceVariant)
        val pairs = listOf(
            Triple("onPrimary", c.onPrimary, c.primary),
            Triple("onPrimaryContainer", c.onPrimaryContainer, c.primaryContainer),
            Triple("onSecondary", c.onSecondary, c.secondary),
            Triple("onSecondaryContainer", c.onSecondaryContainer, c.secondaryContainer),
            Triple("onTertiary", c.onTertiary, c.tertiary),
            Triple("onTertiaryContainer", c.onTertiaryContainer, c.tertiaryContainer),
            Triple("onError", c.onError, c.error),
            Triple("onErrorContainer", c.onErrorContainer, c.errorContainer),
            Triple("inverseOnSurface", c.inverseOnSurface, c.inverseSurface),
            Triple("onOngoing", t.onOngoing, t.ongoing),
        )
        pairs.forEach { (name, fg, bg) -> text(name, fg, bg) }
        checkComponents(spec, ::text, ::ui)
    }

    private fun checkComponents(
        spec: ThemeSpec,
        text: (String, Color, Color) -> Unit,
        ui: (String, Color, Color) -> Unit,
    ) = with(spec.components) {
        text("card content", card.content, card.container)
        text("list headline", listItem.headline, listItem.container)
        text("list supporting", listItem.supporting, listItem.container)
        ui("list icon", listItem.icon, listItem.container)
        ui("switch on: thumb/track", switch.checkedThumb, switch.checkedTrack)
        ui("switch off: thumb/track", switch.uncheckedThumb, switch.uncheckedTrack)
        ui("switch off: border/card", switch.uncheckedBorder, card.container)
        text("button", button.content, button.container)
        // A transparent outlined button shows whatever it sits on: a card or the page.
        val behind = if (outlinedButton.container.alpha == 0f) listOf(card.container, spec.colors.surface) else listOf(outlinedButton.container)
        behind.forEach { text("outlined button", outlinedButton.content, it) }
        text("top bar title", topBar.title, topBar.container)
        ui("top bar icon", topBar.icon, topBar.container)
        text("nav selected label", navBar.selectedLabel, navBar.container)
        text("nav unselected", navBar.unselected, navBar.container)
        // The desktop side list writes the selected label on the indicator too.
        text("nav selected on indicator", navBar.selectedIcon, navBar.indicator)
    }

    private fun assertRatio(spec: ThemeSpec, name: String, fg: Color, bg: Color, min: Double) {
        val ratio = contrast(fg, bg)
        if (ratio < min) failures += "${spec.label} $name: ${(ratio * 100).toInt() / 100.0}:1 < $min:1 ($fg on $bg)"
    }

    private companion object {
        const val TEXT = 4.5
        const val NON_TEXT = 3.0
    }
}
