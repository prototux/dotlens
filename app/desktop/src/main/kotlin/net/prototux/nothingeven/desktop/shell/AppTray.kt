package net.prototux.nothingeven.desktop.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.rememberTrayState
import net.prototux.nothingeven.desktop.NotificationRoute
import net.prototux.nothingeven.ui.home.Connection

/**
 * The tray icon (AWT SystemTray, where the desktop has a tray; the caller checks `isTraySupported`): link
 * state as icon and tooltip, the window toggle and the quick actions. While shown it is also the
 * notification fallback when there is no notification server.
 */
@Composable
internal fun ApplicationScope.AppTray(
    line: LinkLine,
    icon: Painter,
    actions: DesktopActions,
    notifications: NotificationRoute,
    windowVisible: Boolean,
    onShowWindow: () -> Unit,
    onHideWindow: () -> Unit,
    onQuit: () -> Unit,
) {
    val tray = rememberTrayState()
    DisposableEffect(tray, notifications) {
        notifications.fallback = { n ->
            tray.sendNotification(Notification(n.title, n.body, Notification.Type.Info))
            true
        }
        onDispose { notifications.fallback = null }
    }
    val running by actions.linkRunning.collectAsState()
    val connected = line.glasses == Connection.Connected
    Tray(icon = icon, state = tray, tooltip = line.tooltip, onAction = onShowWindow) {
        Item(line.title, enabled = false, onClick = {})
        Separator()
        Item(if (windowVisible) "Hide window" else "Show window", onClick = if (windowVisible) onHideWindow else onShowWindow)
        Item(if (running) "Disconnect" else "Connect", onClick = if (running) actions::disconnect else actions::connect)
        Item("Send test notification", enabled = connected, onClick = actions::sendTestNotification)
        Item("Refresh dashboard", enabled = connected, onClick = actions::refreshDashboard)
        Separator()
        Item("Quit ${LinkLine.APP}", onClick = onQuit)
    }
}
