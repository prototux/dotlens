package net.prototux.nothingeven.desktop.shell

import java.awt.Frame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.desktop.DesktopAlerts
import net.prototux.nothingeven.desktop.DesktopGraph
import net.prototux.nothingeven.desktop.NotificationRoute
import net.prototux.nothingeven.desktop.stateDir
import net.prototux.nothingeven.platform.desktop.ui.notify.FreedesktopNotifier
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.toOutcome
import net.prototux.nothingeven.ui.graph.live.LiveDevices

/** The main window, once it exists; file choosers are modal to it. */
internal class ParentWindow {
    @Volatile
    var frame: Frame? = null
}

/** [DeviceControl] on the desktop's [LiveDevices]: a session runs from start-up until the user disconnects. */
internal class SessionControl(private val devices: LiveDevices, scope: CoroutineScope) : DeviceControl {
    override val running: StateFlow<Boolean> =
        devices.session.map { it != null }.stateIn(scope, SharingStarted.Eagerly, devices.session.value != null)

    override suspend fun connect(): Outcome = devices.start()

    override suspend fun disconnect(): Outcome {
        devices.stop()
        return Outcome.Ok("Disconnected; the glasses stay paired. Connect again from the tray or the Devices screen.")
    }

    override suspend fun sendTestNotification(): Outcome = devices.sendTestNotification().toOutcome()

    override suspend fun refreshDashboard(): Outcome = devices.refreshDashboard().toOutcome()
}

/**
 * Everything the desktop window adds around the shared screens: the link line for the title and tray, the
 * menu and tray actions, the window memory, and desktop notifications for answers and conflicts.
 */
internal class DesktopShell(val graph: DesktopGraph) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log: (String) -> Unit = graph.diagnostics::append
    private val raises = MutableStateFlow(0)

    val link: StateFlow<LinkLine> = LinkLine.follow(graph.devices, scope)
    val actions = DesktopActions(
        settings = graph.settings,
        devices = SessionControl(graph.devices, scope),
        debugBundle = graph.debugBundle::export,
        scope = scope,
    )
    val memory = WindowMemory(stateDir().resolve("window.properties"), log)

    /** Counts requests to bring the window up (a notification or the tray clicked); the window follows it. */
    val raiseRequests: StateFlow<Int> = raises.asStateFlow()

    /** Set by the window: true while it is shown and has the focus, so alerts stay quiet. */
    @Volatile
    var userIsLooking: Boolean = false

    val notifications = NotificationRoute(FreedesktopNotifier.connect(onActivate = ::raise, log = log), log)

    init {
        DesktopAlerts.of(graph, { userIsLooking }, notifications::show).start(scope)
    }

    fun raise() = raises.update { it + 1 }

    override fun close() {
        scope.cancel()
        notifications.close()
        graph.close()
    }
}
