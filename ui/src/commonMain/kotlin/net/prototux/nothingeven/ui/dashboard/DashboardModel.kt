package net.prototux.nothingeven.ui.dashboard

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.toOutcome
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.DashboardSettings
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.ProviderChoice
import net.prototux.nothingeven.ui.model.WidgetKind
import net.prototux.nothingeven.ui.model.WidgetSettings

data class WidgetUi(val settings: WidgetSettings, val choices: List<ProviderChoice>) {
    val kind: WidgetKind get() = settings.kind
    val provider: ProviderChoice? get() = choices.firstOrNull { it.id == settings.provider }
}

data class DashboardUi(
    val widgets: List<WidgetUi> = emptyList(),
    val refreshMinutes: Int = DashboardSettings.DEFAULT_REFRESH_MINUTES,
    val actions: ActionStatus = ActionStatus(),
)

/** Which widgets the glasses dashboard shows, in which order, from which provider, how often refreshed. */
class DashboardModel(private val graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)

    val state: StateFlow<DashboardUi> = combine(graph.settings.settings, actions.status) { s, a -> s.toUi(a) }
        .stateIn(scope, SharingStarted.Eagerly, graph.settings.settings.value.toUi(ActionStatus()))

    fun setEnabled(kind: WidgetKind, on: Boolean) = edit { it.update(kind) { w -> w.copy(enabled = on) } }

    fun move(kind: WidgetKind, by: Int) = edit { it.move(kind, by) }

    /** Ignored for an Even-cloud provider while Even cloud is not allowed for the dashboard. */
    fun setProvider(kind: WidgetKind, id: String) = editor.edit(SAVE) { s ->
        val choice = kind.provider(id)
        if (choice == null || choice !in choicesFor(kind, s)) s
        else s.copy(dashboard = s.dashboard.update(kind) { it.copy(provider = id) })
    }

    fun setRefreshMinutes(minutes: Int) {
        if (minutes in DashboardSettings.REFRESH_CHOICES) edit { it.copy(refreshMinutes = minutes) }
    }

    fun refreshNow() = actions.run(REFRESH) { graph.devices.refreshDashboard().toOutcome() }

    fun dismissNotice() = actions.dismiss()

    private fun edit(change: (DashboardSettings) -> DashboardSettings) =
        editor.edit(SAVE) { s -> s.copy(dashboard = change(s.dashboard)) }

    private fun AppSettings.toUi(a: ActionStatus) = DashboardUi(
        widgets = dashboard.widgets.map { WidgetUi(it, choicesFor(it.kind, this)) },
        refreshMinutes = dashboard.refreshMinutes,
        actions = a,
    )

    companion object {
        const val SAVE = "Save dashboard settings"
        const val REFRESH = "Refresh dashboard"

        /** Even-cloud providers are hidden unless the master switch and the dashboard's own toggle allow them. */
        fun choicesFor(kind: WidgetKind, s: AppSettings): List<ProviderChoice> =
            kind.providers.filter { !it.evenCloud || s.mayUseEvenCloud(Feature.Dashboard) }
    }
}
