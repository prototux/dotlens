package net.prototux.nothingeven.ui.theme

import androidx.compose.material3.ColorScheme
import net.prototux.nothingeven.ui.model.ThemeId

/** Builds a [ThemeSpec] without any composition, so themes are plain values and testable. */
object ThemeSpecs {
    /** [dynamic] is the platform's wallpaper scheme (Android 12+); only the Material theme uses it. */
    fun build(id: ThemeId, dark: Boolean, fonts: ThemeFonts, dynamic: ColorScheme? = null): ThemeSpec = when (id) {
        ThemeId.Material -> MaterialSpec.build(dark, dynamic)
        ThemeId.Nothing -> NothingSpec.build(dark, fonts)
        ThemeId.Even -> EvenSpec.build(dark, fonts)
    }
}
