package net.prototux.nothingeven.ui.apps.navigate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.ui.apps.editApps
import net.prototux.nothingeven.ui.apps.refused
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Guidance
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Place
import net.prototux.nothingeven.ui.graph.SourceStatus
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.EndpointKind
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.NavSource
import net.prototux.nothingeven.ui.model.NavigateSettings
import net.prototux.nothingeven.ui.model.RouterId
import net.prototux.nothingeven.ui.model.TileUrl
import net.prototux.nothingeven.ui.model.TravelProfile
import net.prototux.nothingeven.ui.model.optionalHttpUrlProblem

data class PlaceSearchUi(val query: String = "", val results: List<Place> = emptyList(), val result: Outcome? = null)

/** [status] is null while the backend has not said; [steps] is what the user does to set it up. */
data class SourceOption(val source: NavSource, val status: SourceStatus?, val steps: List<String>) {
    /** Unknown counts as usable: picking it shows what is missing once the backend reports. */
    val pickable: Boolean get() = status?.available != false
}

data class NavigateUi(
    val settings: NavigateSettings = NavigateSettings(),
    /** The Nominatim URL (`[navigation] geocoder_url`): Navigate's servers have no provider form yet, so they stay here. */
    val geocoderUrl: String = "",
    val enabled: Boolean = true,
    val search: PlaceSearchUi = PlaceSearchUi(),
    val favorites: List<Place> = emptyList(),
    val recent: List<Place> = emptyList(),
    val guidance: Guidance? = null,
    val sources: List<SourceOption> = emptyList(),
    val actions: ActionStatus = ActionStatus(),
)

/** Navigate: destination search, favourites and recent places, the guidance source (D28), router and tiles. */
class NavigateModel(graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val backend = graph.apps.navigate
    private val search = MutableStateFlow(PlaceSearchUi())

    private val places = combine(backend.favorites, backend.recent, backend.guidance, backend.sources) { f, r, g, src -> Places(f, r, g, src) }

    private data class Places(
        val favorites: List<Place>,
        val recent: List<Place>,
        val guidance: Guidance?,
        val sources: Map<NavSource, SourceStatus>,
    )

    val state: StateFlow<NavigateUi> = combine(graph.settings.settings, search, places, actions.status) { s, q, p, a -> s.toUi(q, p, a) }
        .stateIn(scope, SharingStarted.Eagerly, NavigateUi(graph.settings.settings.value.apps.navigate))

    fun search(query: String) {
        val q = query.trim()
        search.update { it.copy(query = query) }
        if (actions.refused(SEARCH, if (q.isEmpty()) "Type a place or an address" else null)) return
        actions.run(SEARCH) {
            val r = backend.search(q)
            val found = (r as? Loaded.Ok)?.value.orEmpty()
            val outcome = when (r) {
                is Loaded.Ok -> Outcome.Ok(if (found.isEmpty()) "Nothing found" else "${found.size} found")
                is Loaded.Failed -> r.outcome
            }
            search.update { it.copy(results = found, result = outcome) }
            outcome
        }
    }

    fun setFavorite(place: Place, on: Boolean) = actions.run(FAVORITE) { backend.setFavorite(place, on) }

    fun clearRecent() = actions.run(CLEAR_RECENT) { backend.clearRecent() }

    fun start(place: Place) {
        if (actions.refused(START, if (!state.value.enabled) "Navigate is turned off in Settings > Features" else null)) return
        actions.run(START) { backend.start(place) }
    }

    fun stop() = actions.run(STOP) { backend.stop() }

    /** Refused for a source this platform cannot use (OsmAnd and CoMaps exist on Android only). */
    fun setSource(source: NavSource) {
        val option = state.value.sources.firstOrNull { it.source == source }
        val problem = if (option?.pickable == false) option.status?.detail ?: "${source.label} is not available here" else null
        if (actions.refused(SAVE, problem)) return
        edit { it.copy(source = source) }
    }

    fun openSetup(source: NavSource) = actions.run(SETUP) { backend.openSetup(source) }

    fun setRouter(router: RouterId) = edit { it.copy(router = router) }

    fun setProfile(profile: TravelProfile) = edit { it.copy(profile = profile) }

    fun setRouterUrl(url: String) {
        if (actions.refused(SAVE, optionalHttpUrlProblem(url, "The router URL"))) return
        edit { it.copy(routerUrl = url.trim()) }
    }

    fun setTileUrl(url: String) {
        if (actions.refused(SAVE, TileUrl.problem(url))) return
        edit { it.copy(tileUrl = url.trim()) }
    }

    /** `[navigation] geocoder_url`, kept in [AppSettings.endpoints] under Maps by the settings mapping. */
    fun setGeocoderUrl(url: String) {
        if (actions.refused(SAVE, optionalHttpUrlProblem(url, "The place search URL"))) return
        editor.edit(SAVE) { s -> s.copy(endpoints = s.endpoints + (EndpointKind.Maps to s.endpoint(EndpointKind.Maps).copy(url = url.trim()))) }
    }

    fun dismissNotice() = actions.dismiss()

    private fun edit(change: (NavigateSettings) -> NavigateSettings) = editor.editApps(SAVE) { it.copy(navigate = change(it.navigate)) }

    private fun AppSettings.toUi(q: PlaceSearchUi, p: Places, a: ActionStatus) = NavigateUi(
        settings = apps.navigate,
        geocoderUrl = endpoint(EndpointKind.Maps).url,
        enabled = feature(Feature.Navigate).enabled,
        search = q,
        favorites = p.favorites,
        recent = p.recent,
        guidance = p.guidance,
        sources = NavSource.entries.map { SourceOption(it, p.sources[it], SourceHelp.steps(it)) },
        actions = a,
    )

    companion object {
        const val SAVE = "Save Navigate settings"
        const val SEARCH = "Search places"
        const val FAVORITE = "Favourite"
        const val CLEAR_RECENT = "Clear recent places"
        const val START = "Navigate"
        const val STOP = "Stop navigation"
        const val SETUP = "Open setup"
    }
}

