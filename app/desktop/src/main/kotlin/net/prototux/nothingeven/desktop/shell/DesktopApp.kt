package net.prototux.nothingeven.desktop.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.HeadlessException
import java.awt.Rectangle
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.ui.NothingEvenApp
import net.prototux.nothingeven.ui.theme.AppTheme

/**
 * The desktop app: one window with the shared screens (the wide layout from 720 dp), the menu bar, the tray
 * icon where the desktop has a tray, and the Help and notice dialogs. Closing the window quits, as before;
 * the tray can hide it instead.
 */
@Composable
internal fun ApplicationScope.DesktopApp(shell: DesktopShell) {
    val start = remember { shell.memory.load().fitted(screens()) }
    val state = rememberWindowState(
        placement = if (start.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
        position = start.position(),
        size = DpSize(start.width.dp, start.height.dp),
    )
    val geometry = remember { GeometryHolder(start) }
    var visible by remember { mutableStateOf(true) }
    var dialog by remember { mutableStateOf<InfoDialog?>(null) }
    val line by shell.link.collectAsState()
    val settings by shell.graph.settings.settings.collectAsState()
    val icon = remember(line.glyph) { StatusIcon(line.glyph) }
    val logo = remember { appLogo() }
    val quit: () -> Unit = {
        shell.memory.save(geometry.current)
        shell.close()
        exitApplication()
    }
    RememberGeometry(state, geometry, shell.memory)

    if (isTraySupported) {
        AppTray(
            line = line,
            icon = icon,
            actions = shell.actions,
            notifications = shell.notifications,
            windowVisible = visible,
            onShowWindow = shell::raise,
            onHideWindow = { visible = false },
            onQuit = quit,
        )
    }

    Window(onCloseRequest = quit, state = state, visible = visible, title = line.title, icon = logo) {
        WindowHooks(window, shell)
        val raises by shell.raiseRequests.collectAsState()
        LaunchedEffect(raises) {
            if (raises == 0) return@LaunchedEffect
            visible = true
            state.isMinimized = false
            window.toFront()
            window.requestFocus()
        }
        AppMenuBar(shell.actions, settings, onDialog = { dialog = it }, onQuit = quit)
        NothingEvenApp(shell.graph)
        // The shared UI themes itself; these dialogs sit outside it, so they take the same theme here.
        AppTheme(settings.theme, settings.darkMode, settings.dynamicColor) {
            ActionNoticeDialog(shell.actions)
            dialog?.let { InfoDialogHost(it) { dialog = null } }
        }
    }
}

private fun WindowGeometry.position(): WindowPosition =
    if (x == null || y == null) WindowPosition(Alignment.Center) else WindowPosition(x.dp, y.dp)

/** Minimum size, the choosers' parent, and whether the user is looking (alerts stay quiet then). */
@Composable
private fun WindowHooks(window: ComposeWindow, shell: DesktopShell) {
    DisposableEffect(window) {
        window.minimumSize = Dimension(WindowGeometry.MIN_WIDTH, WindowGeometry.MIN_HEIGHT)
        shell.graph.parentWindow.frame = window
        val focus = object : WindowAdapter() {
            override fun windowGainedFocus(e: WindowEvent) {
                shell.userIsLooking = true
            }

            override fun windowLostFocus(e: WindowEvent) {
                shell.userIsLooking = false
            }
        }
        window.addWindowFocusListener(focus)
        shell.userIsLooking = window.isFocused
        onDispose {
            window.removeWindowFocusListener(focus)
            shell.userIsLooking = false
            if (shell.graph.parentWindow.frame === window) shell.graph.parentWindow.frame = null
        }
    }
}

/** The last geometry seen, read on quit so the newest one is saved even inside the debounce. */
private class GeometryHolder(@Volatile var current: WindowGeometry)

@OptIn(FlowPreview::class)
@Composable
private fun RememberGeometry(state: WindowState, holder: GeometryHolder, memory: WindowMemory) {
    LaunchedEffect(state) {
        snapshotFlow { Triple(state.placement, state.position, state.size) }
            .drop(1)
            .map { (placement, position, size) ->
                val at = position.takeIf { it.isSpecified }
                val last = holder.current
                last.next(
                    floating = placement == WindowPlacement.Floating,
                    maximized = placement == WindowPlacement.Maximized,
                    x = at?.x?.value?.roundToInt(),
                    y = at?.y?.value?.roundToInt(),
                    width = if (size.isSpecified) size.width.value.roundToInt() else last.width,
                    height = if (size.isSpecified) size.height.value.roundToInt() else last.height,
                ).also { holder.current = it }
            }
            .debounce(SAVE_DELAY_MS)
            .collect { withContext(Dispatchers.IO) { memory.save(it) } }
    }
}

private const val SAVE_DELAY_MS = 1_000L

/** Every screen's bounds; none when there is no display (the window then uses the defaults). */
private fun screens(): List<Rectangle> = try {
    GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds }
} catch (e: HeadlessException) {
    emptyList()
}

/** The app logo (tools/brand/make_logo.py) for the window; the tray keeps the link-status icon. */
private fun appLogo() = BitmapPainter(
    checkNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png")) { "icon.png missing" }
        .use(::loadImageBitmap),
)
