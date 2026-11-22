package net.prototux.nothingeven.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

// minSdk is 31, so Material You colours are always available.
@Composable
internal actual fun dynamicColorScheme(dark: Boolean): ColorScheme? {
    val context = LocalContext.current
    return remember(context, dark) { if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context) }
}

internal actual val supportsDynamicColor: Boolean = true
