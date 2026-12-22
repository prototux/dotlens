package net.prototux.dotlens.ui.dashboard

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.dotlens.core.device.DashboardLook
import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.features.dashboard.DashboardFeature
import net.prototux.dotlens.ui.common.ActionStatus
import net.prototux.dotlens.ui.common.ActionTracker
import net.prototux.dotlens.ui.common.SettingsEditor
import net.prototux.dotlens.ui.graph.AppGraph
import net.prototux.dotlens.ui.graph.Outcome
import net.prototux.dotlens.ui.graph.toOutcome
import net.prototux.dotlens.ui.model.AppSettings
import net.prototux.dotlens.ui.model.DashboardInput
import net.prototux.dotlens.ui.model.DashboardSettings
import net.prototux.dotlens.ui.model.Feature
import net.prototux.dotlens.ui.model.Parsed
import net.prototux.dotlens.ui.model.ProviderChoice
import net.prototux.dotlens.ui.model.WeatherLocation
import net.prototux.dotlens.ui.model.WidgetKind
import net.prototux.dotlens.ui.model.WidgetSettings

data class WidgetUi(val settings: WidgetSettings, val choices: List<ProviderChoice>) {
    val kind: WidgetKind get() = settings.kind
    val provider: ProviderChoice? get() = choices.firstOrNull { it.id == settings.provider }
}

data class DashboardUi(
    val widgets: List<WidgetUi> = emptyList(),
    val refreshMinutes: Int = DashboardSettings.DEFAULT_REFRESH_MINUTES,
    val weather: WeatherLocation? = null,
    val stockSymbols: List<String> = emptyList(),
    val look: DashboardLook = DashboardLook(),
    /** The glasses let the phone choose layout and units (G1). */
    val hasLook: Boolean = false,
    val actions: ActionStatus = ActionStatus(),
) {
    /** Symbols past the glasses' slot count are kept but not shown. */
    val hiddenSymbols: List<String> get() = stockSymbols.drop(DashboardFeature.MAX_STOCKS)
}

/** Which widgets the glasses dashboard shows, in which order, from which provider, how often refreshed. */
class DashboardModel(private val graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)

    val state: StateFlow<DashboardUi> = combine(graph.settings.settings, actions.status, graph.devices.capabilities) { s, a, c ->
        s.toUi(a).copy(hasLook = c?.model == GlassesModel.G1)
    }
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

    /** Coordinates in decimal degrees; all three blank clears the location. Rejected input is reported, not saved. */
    fun setWeatherLocation(name: String, latitude: String, longitude: String) =
        when (val p = DashboardInput.location(name, latitude, longitude)) {
            is Parsed.Bad -> actions.report(SAVE, Outcome.Failed(p.problem))
            is Parsed.Ok -> edit { it.copy(weather = p.value) }
        }

    fun setStockSymbols(text: String) = when (val p = DashboardInput.symbols(text)) {
        is Parsed.Bad -> actions.report(SAVE, Outcome.Failed(p.problem))
        is Parsed.Ok -> edit { it.copy(stockSymbols = p.value) }
    }

    fun setLook(look: DashboardLook) = edit { it.copy(look = look) }

    fun refreshNow() = actions.run(REFRESH) { graph.devices.refreshDashboard().toOutcome() }

    fun dismissNotice() = actions.dismiss()

    private fun edit(change: (DashboardSettings) -> DashboardSettings) =
        editor.edit(SAVE) { s -> s.copy(dashboard = change(s.dashboard)) }

    private fun AppSettings.toUi(a: ActionStatus) = DashboardUi(
        widgets = dashboard.widgets.map { WidgetUi(it, choicesFor(it.kind, this)) },
        refreshMinutes = dashboard.refreshMinutes,
        weather = dashboard.weather,
        stockSymbols = dashboard.stockSymbols,
        look = dashboard.look,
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
