package net.prototux.nothingeven.ui.apps.quicklist

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.ui.apps.editApps
import net.prototux.nothingeven.ui.apps.refused
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.TaskAppStatus
import net.prototux.nothingeven.ui.graph.TaskItem
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.QuickListBackendId
import net.prototux.nothingeven.ui.model.QuickListSettings
import net.prototux.nothingeven.ui.model.TaskProviderApp
import net.prototux.nothingeven.ui.providers.ProviderKinds
import net.prototux.nothingeven.ui.providers.ProvidersModel

data class QuickListUi(
    val settings: QuickListSettings = QuickListSettings(),
    val enabled: Boolean = true,
    /** Back-ends this platform runs; the others are shown as unavailable. */
    val available: Set<QuickListBackendId> = setOf(QuickListBackendId.Local),
    val items: List<TaskItem> = emptyList(),
    val problem: String? = null,
    val taskApps: List<TaskAppStatus> = emptyList(),
    val actions: ActionStatus = ActionStatus(),
)

/**
 * QuickList: the back-end (D30) and the list itself (add, tick, delete). The CalDAV back-end uses the CalDAV account
 * set up in Providers (D44), which [caldav] summarises with its link.
 */
class QuickListModel(graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val backend = graph.apps.quickList

    /** The shared CalDAV account (D44); its fields and test are on the Providers screen. */
    val caldav = ProvidersModel(graph, scope, listOf(ProviderKinds.CALDAV_ACCOUNT))

    private val data = combine(backend.items, backend.problem, backend.taskApps, ::Data)

    private data class Data(val items: List<TaskItem>, val problem: String?, val apps: List<TaskAppStatus>)

    val state: StateFlow<QuickListUi> = combine(graph.settings.settings, data, actions.status) { s, d, a ->
        val q = s.apps.quickList
        QuickListUi(
            settings = q,
            enabled = s.feature(Feature.QuickList).enabled,
            available = backend.backends,
            items = d.items,
            problem = d.problem,
            taskApps = d.apps,
            actions = a,
        )
    }.stateIn(scope, SharingStarted.Eagerly, QuickListUi(graph.settings.settings.value.apps.quickList, available = backend.backends))

    fun setBackend(id: QuickListBackendId) {
        if (actions.refused(SAVE, if (id !in backend.backends) "${id.label} is not available on this device" else null)) return
        edit(SAVE) { it.copy(backend = id) }
    }

    fun setTaskApp(app: TaskProviderApp) = edit(SAVE) { it.copy(taskApp = app) }

    fun requestAccess(app: TaskProviderApp) = actions.run(ACCESS) { backend.requestAccess(app) }

    fun add(title: String) {
        val t = title.trim()
        if (actions.refused(ADD, if (t.isEmpty()) "Type the item first" else null)) return
        actions.run(ADD) { backend.add(t) }
    }

    fun setDone(id: String, done: Boolean) = actions.run(TICK) { backend.setDone(id, done) }

    fun delete(id: String) = actions.run(DELETE) { backend.delete(id) }

    fun refresh() = actions.run(REFRESH) { backend.refresh() }

    fun dismissNotice() = actions.dismiss()

    private fun edit(name: String, change: (QuickListSettings) -> QuickListSettings) = editor.editApps(name) { it.copy(quickList = change(it.quickList)) }

    companion object {
        const val SAVE = "Save QuickList settings"
        const val ACCESS = "Allow task access"
        const val ADD = "Add item"
        const val TICK = "Tick item"
        const val DELETE = "Delete item"
        const val REFRESH = "Refresh QuickList"
    }
}
