package net.prototux.nothingeven.ui.theme

import androidx.compose.runtime.Composable

/**
 * Dark or light status and navigation bar icons to match the app's own dark mode, which may differ from the
 * system's (Settings > Display). Android only; nothing on the desktop.
 */
@Composable
internal expect fun SystemBarIcons(darkBackground: Boolean)
