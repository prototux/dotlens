package net.prototux.nothingeven.ui.apps.quicklist

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.ui.apps.CalDavAccountEditor
import net.prototux.nothingeven.ui.apps.CalDavUi
import net.prototux.nothingeven.ui.apps.editApps
import net.prototux.nothingeven.ui.apps.refused
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.AppSecret
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.TaskAppStatus
import net.prototux.nothingeven.ui.graph.TaskItem
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.QuickListBackendId
import net.prototux.nothingeven.ui.model.QuickListSettings
import net.prototux.nothingeven.ui.model.TaskProviderApp

data class QuickListUi(
    val settings: QuickListSettings = QuickListSettings(),
    val enabled: Boolean = true,
    /** Back-ends this platform runs; the others are shown as unavailable. */
    val available: Set<QuickListBackendId> = setOf(QuickListBackendId.Local),
    val items: List<TaskItem> = emptyList(),
    val problem: String? = null,
    val caldav: CalDavUi = CalDavUi(),
    val taskApps: List<TaskAppStatus> = emptyList(),
    val actions: ActionStatus = ActionStatus(),
)

/** QuickList: the back-end (D30) and its account, and the list itself (add, tick, delete). */
class QuickListModel(graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val backend = graph.apps.quickList
    private val secrets = graph.apps.secrets

    val account = CalDavAccountEditor(
        actions, secrets, AppSecret.QuickListPassword,
        current = { graph.settings.settings.value.apps.quickList.account },
        save = { change -> edit(CalDavAccountEditor.SAVE) { it.copy(account = change(it.account)) } },
        test = backend::testAccount,
    )

    private val data = combine(backend.items, backend.problem, backend.taskApps, secrets.stored, account.testResult) { i, p, t, st, r ->
        Data(i, p, t, st, r)
    }

    private data class Data(
        val items: List<TaskItem>,
        val problem: String?,
        val apps: List<TaskAppStatus>,
        val stored: Set<AppSecret>,
        val test: Outcome?,
    )

    val state: StateFlow<QuickListUi> = combine(graph.settings.settings, data, actions.status) { s, d, a ->
        val q = s.apps.quickList
        QuickListUi(
            settings = q,
            enabled = s.feature(Feature.QuickList).enabled,
            available = backend.backends,
            items = d.items,
            problem = d.problem,
            caldav = account.ui(q.account, d.stored, a.isRunning(CalDavAccountEditor.TEST), d.test),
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
