package net.prototux.nothingeven.desktop.shell

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.desktop.DesktopConfigTransfer
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.Notice
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.SettingsStore
import net.prototux.nothingeven.ui.model.DarkMode
import net.prototux.nothingeven.ui.model.ThemeId

/** The tray's quick actions on the glasses: the session (the desktop's `LiveDevices.start`/`stop`) and two pushes. */
internal interface DeviceControl {
    /** True while a session runs (connected or trying to). */
    val running: StateFlow<Boolean>

    suspend fun connect(): Outcome
    suspend fun disconnect(): Outcome
    suspend fun sendTestNotification(): Outcome
    suspend fun refreshDashboard(): Outcome
}

/**
 * What the menu bar and the tray do. Results come back as [notice]: always for the file actions, only on
 * failure for the quick ones (a theme switch needs no "done"), never for a chooser the user closed.
 */
internal class DesktopActions(
    private val settings: SettingsStore,
    private val devices: DeviceControl,
    private val debugBundle: suspend () -> Outcome,
    scope: CoroutineScope,
) {
    private val tracker = ActionTracker(scope)

    val notice: StateFlow<Notice?> =
        tracker.status.map { s -> s.last?.takeIf { worthTelling(it) } }.stateIn(scope, SharingStarted.Eagerly, null)

    val linkRunning: StateFlow<Boolean> get() = devices.running

    fun importConfig() = run(IMPORT) { settings.import() }

    fun exportConfig() = run(EXPORT) { settings.export() }

    fun exportDebugBundle() = run(DEBUG_BUNDLE) { debugBundle() }

    fun setTheme(theme: ThemeId) = run(THEME) { settings.update { it.copy(theme = theme) } }

    fun setDarkMode(mode: DarkMode) = run(DARK_MODE) { settings.update { it.copy(darkMode = mode) } }

    fun connect() = run(CONNECT) { devices.connect() }

    fun disconnect() = run(DISCONNECT) { devices.disconnect() }

    fun sendTestNotification() = run(TEST_NOTIFICATION) { devices.sendTestNotification() }

    fun refreshDashboard() = run(REFRESH_DASHBOARD) { devices.refreshDashboard() }

    fun dismiss() = tracker.dismiss()

    private fun run(action: String, block: suspend () -> Outcome) {
        tracker.run(action, block)
    }

    companion object {
        const val IMPORT = "Import config"
        const val EXPORT = "Export config"
        const val DEBUG_BUNDLE = "Export debug bundle"
        const val THEME = "Theme"
        const val DARK_MODE = "Light or dark"
        const val CONNECT = "Connect"
        const val DISCONNECT = "Disconnect"
        const val TEST_NOTIFICATION = "Test notification"
        const val REFRESH_DASHBOARD = "Refresh dashboard"

        /** Actions whose success is news: the notice says where the file went or what the import kept. */
        private val REPORTED = setOf(IMPORT, EXPORT, DEBUG_BUNDLE, TEST_NOTIFICATION)

        fun worthTelling(n: Notice): Boolean = when {
            n.outcome == DesktopConfigTransfer.CANCELLED -> false
            n.outcome is Outcome.Ok -> n.action in REPORTED
            else -> true
        }
    }
}
