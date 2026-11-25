package net.prototux.nothingeven.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowInsetsController
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView

// The app draws behind transparent bars (enableEdgeToEdge in MainActivity), so their icons must contrast with
// the app's background, not with the system theme. minSdk 31: WindowInsetsController is always there.
@Composable
internal actual fun SystemBarIcons(darkBackground: Boolean) {
    val view = LocalView.current
    SideEffect {
        val controller = view.context.activity()?.window?.insetsController ?: return@SideEffect
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        controller.setSystemBarsAppearance(if (darkBackground) 0 else light, light)
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
