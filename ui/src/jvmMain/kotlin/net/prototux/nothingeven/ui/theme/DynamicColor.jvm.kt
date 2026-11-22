package net.prototux.nothingeven.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

// The desktop has no wallpaper colour scheme to follow.
@Composable
internal actual fun dynamicColorScheme(dark: Boolean): ColorScheme? = null

internal actual val supportsDynamicColor: Boolean = false
