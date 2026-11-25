package net.prototux.nothingeven.ui.notifications

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.common.guarded
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.toOutcome
import net.prototux.nothingeven.ui.model.NotificationSettings

data class NotificationsUi(
    val enabled: Boolean = true,
    /** Configured apps plus installed ones not configured yet (off), sorted by name. */
    val apps: List<NotificationApp> = emptyList(),
    val actions: ActionStatus = ActionStatus(),
    /** D57: every app is forwarded; the per-app switches are kept for when this goes off. */
    val forwardAll: Boolean = false,
)

/**
 * Which apps may show notifications on the glasses. Every change is saved, then the allow-list is sent;
 * sends run one at a time and a burst of changes ends with one send of the latest list.
 */
class NotificationsModel(private val graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)

    /** Conflated: requests made while a send runs collapse into one more send, which reads the latest list. */
    private val pushes = Channel<Unit>(Channel.CONFLATED)

    val state: StateFlow<NotificationsUi> =
        combine(graph.settings.settings, graph.installedApps, actions.status) { s, installed, a ->
            NotificationsUi(s.notifications.enabled, merge(s.notifications.apps, installed), a, s.notifications.forwardAll)
        }.stateIn(scope, SharingStarted.Eagerly, NotificationsUi())

    init {
        scope.launch { pushes.consumeEach { push() } }
    }

    fun setEnabled(on: Boolean) = edit { it.copy(enabled = on) }

    /** D57: off by default; on forwards every app, off goes back to the allow list. */
    fun setForwardAll(on: Boolean) = edit { it.copy(forwardAll = on) }

    fun setAllowed(appId: String, on: Boolean) = edit { n ->
        val known = n.apps.any { it.appId == appId }
        val apps = if (known) {
            n.apps.map { if (it.appId == appId) it.copy(enabled = on) else it }
        } else {
            val installed = graph.installedApps.value.firstOrNull { it.appId == appId } ?: return@edit n
            n.apps + installed.copy(enabled = on)
        }
        n.copy(apps = apps)
    }

    /** For platforms without an app list (desktop): add an app id by hand, allowed at once. */
    fun addApp(appId: String, name: String): Boolean {
        val id = appId.trim()
        if (id.isEmpty()) {
            actions.report(ADD_APP, Outcome.Failed("Enter the app id"))
            return false
        }
        edit { n ->
            if (n.apps.any { it.appId == id }) n
            else n.copy(apps = n.apps + NotificationApp(id, name.trim().ifEmpty { id }, enabled = true))
        }
        return true
    }

    fun removeApp(appId: String) = edit { n -> n.copy(apps = n.apps.filterNot { it.appId == appId }) }

    /** Sends the current list again (after reconnecting, or when the last send failed). */
    fun sendNow() {
        pushes.trySend(Unit)
    }

    fun dismissNotice() = actions.dismiss()

    private fun edit(change: (NotificationSettings) -> NotificationSettings) =
        editor.edit(SAVE, then = ::sendNow) { s -> s.copy(notifications = change(s.notifications)) }

    private suspend fun push() {
        val n = graph.settings.settings.value.notifications
        val outcome = guarded {
            if (n.enabled && n.forwardAll) graph.devices.allowAllApps().toOutcome() else graph.devices.setAllowedApps(n.effectiveApps()).toOutcome()
        }
        actions.report(SEND, outcome)
    }

    companion object {
        const val SAVE = "Save notification settings"
        const val SEND = "Send allow-list"
        const val ADD_APP = "Add app"

        fun merge(configured: List<NotificationApp>, installed: List<NotificationApp>): List<NotificationApp> {
            val ids = configured.mapTo(HashSet()) { it.appId }
            val extra = installed.filter { it.appId !in ids }.map { it.copy(enabled = false) }
            return (configured + extra).sortedBy { it.name.lowercase() }
        }
    }
}
