package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.features.navigate.NavigateFeature
import net.prototux.nothingeven.core.features.navigate.NavigateStatus
import net.prototux.nothingeven.core.features.navigate.TripTarget
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.nav.GeocoderProvider
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.graph.Guidance
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.NavigateBackend
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Place
import net.prototux.nothingeven.ui.graph.SourceStatus
import net.prototux.nothingeven.ui.model.NavSource
import kotlin.concurrent.Volatile
import net.prototux.nothingeven.core.providers.nav.Place as GeoPlace

/**
 * The Navigate screen: place search on the geocoder ([geocoder]), the favourites and recent places of
 * `[navigation]` (`name=lat,lon` or `name=address`, as the glasses' list reads them), trips started and followed
 * on the current glasses session's feature, and the guidance sources this platform has ([handoff]: the hand-off
 * apps' ids, `osmand` and `comaps` on Android). A place without coordinates (an address favourite) has NaN ones.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveNavigate(
    private val config: StateFlow<AppConfig>,
    private val saveConfig: suspend ((AppConfig) -> AppConfig) -> Unit,
    private val geocoder: () -> GeocoderProvider?,
    sessions: StateFlow<GlassesSession?>,
    handoff: Set<String>,
    scope: CoroutineScope,
) : NavigateBackend {
    private val feature: StateFlow<NavigateFeature?> =
        sessions.map { it?.apps?.navigate }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The last place started here, so the guidance card names it with its address. */
    @Volatile
    private var started: Place? = null

    override val favorites: StateFlow<List<Place>> = config.map { c -> c.navigation.favorites.map(::placeOf) }
        .stateIn(scope, SharingStarted.Eagerly, config.value.navigation.favorites.map(::placeOf))

    override val recent: StateFlow<List<Place>> = config.map { c -> c.navigation.recent.map(::placeOf) }
        .stateIn(scope, SharingStarted.Eagerly, config.value.navigation.recent.map(::placeOf))

    override val guidance: StateFlow<Guidance?> = combine(
        feature.flatMapLatest { f -> f?.status ?: flowOf(NavigateStatus.Idle) },
        config.map { NavSource.entries.firstOrNull { s -> s.config == it.navigation.app } ?: NavSource.Own },
    ) { status, source -> guidanceOf(status, source) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    override val sources: StateFlow<Map<NavSource, SourceStatus>> = config.map { sourcesOf(it, handoff) }
        .stateIn(scope, SharingStarted.Eagerly, sourcesOf(config.value, handoff))

    override suspend fun search(query: String): Loaded<List<Place>> {
        val g = geocoder() ?: return Loaded.Failed(Outcome.Failed("No place search is set up; add one in Providers (Your servers on this screen)"))
        return when (val r = g.search(query, near = null, limit = SEARCH_LIMIT)) {
            is ProviderResult.Ok -> Loaded.Ok(r.value.map(::found))
            is ProviderResult.Failed -> Loaded.Failed(Outcome.Failed(r.error.message))
        }
    }

    override suspend fun setFavorite(place: Place, favorite: Boolean): Outcome {
        val name = nameOf(place.name)
        saveConfig { c ->
            val kept = c.navigation.favorites.filterNot { placeOf(it).name == name }
            c.copy(navigation = c.navigation.copy(favorites = if (favorite) kept + entryOf(place) else kept))
        }
        return Outcome.Ok()
    }

    override suspend fun clearRecent(): Outcome {
        saveConfig { it.copy(navigation = it.navigation.copy(recent = emptyList())) }
        return Outcome.Ok()
    }

    /** The feature adds the place to the recent ones once the trip is planned. */
    override suspend fun start(place: Place): Outcome {
        val f = feature.value ?: return NOT_CONNECTED
        started = place
        if (place.hasPosition) f.navigateTo(TripTarget.Known(GeoPlace(place.name, LatLon(place.latitude, place.longitude))))
        else f.navigateTo(place.address.ifBlank { place.name })
        return Outcome.Ok("Planning the route to ${place.name}")
    }

    override suspend fun stop(): Outcome {
        val f = feature.value ?: return NOT_CONNECTED
        f.stop()
        return Outcome.Ok()
    }

    override suspend fun openSetup(source: NavSource): Outcome = Outcome.Unsupported(
        if (source == NavSource.Own) "This app's routing is set up below (router and tiles)"
        else "Finish the setup in ${source.label} itself, following the steps above",
    )

    private fun guidanceOf(status: NavigateStatus, source: NavSource): Guidance? = when (status) {
        is NavigateStatus.Planning -> Guidance(destination(status.destination), source, "Planning the route…")
        is NavigateStatus.Guiding -> {
            val g = status.guidance
            val text = g?.let { listOf(it.distance, it.road, it.eta.takeIf(String::isNotBlank)?.let { eta -> "arrival $eta" }) }
                ?.filterNotNull()?.filter { it.isNotBlank() }?.joinToString(" · ")
            Guidance(destination(status.destination), source, text?.ifBlank { null } ?: "Waiting for the first turn")
        }
        else -> null
    }

    private fun destination(name: String): Place = started?.takeIf { it.name == name } ?: Place(name, "", Double.NaN, Double.NaN)

    private companion object {
        const val SEARCH_LIMIT = 8
        val NOT_CONNECTED = Outcome.Failed("the glasses are not connected")
    }
}

/** A `name=destination` entry of `[navigation] favorites` or `recent`; coordinates when the destination is `lat,lon`. */
private fun placeOf(entry: String): Place {
    val name = if ('=' in entry) entry.substringBefore('=').trim() else entry.trim()
    val dest = if ('=' in entry) entry.substringAfter('=').trim() else entry.trim()
    val at = LatLon.parse(dest)
    return if (at != null) Place(name, "", at.lat, at.lon) else Place(name, dest, Double.NaN, Double.NaN)
}

/** A place as a `[navigation]` entry: its coordinates when known, else its address. */
private fun entryOf(place: Place): String =
    nameOf(place.name) + "=" + if (place.hasPosition) "${place.latitude},${place.longitude}" else place.address.ifBlank { place.name }

/** The glasses' list shows a short name: the part before the first comma, without `=` (it would split the entry). */
private fun nameOf(label: String): String = label.substringBefore(',').replace('=', ' ').trim().ifEmpty { label.replace('=', ' ').trim() }

private fun found(p: GeoPlace) = Place(nameOf(p.name), p.name, p.position.lat, p.position.lon)

private val Place.hasPosition: Boolean get() = !latitude.isNaN() && !longitude.isNaN()

/** The own router is the `router` provider (D44); without a URL it would use a public demo server, so it asks for one. */
private fun sourcesOf(c: AppConfig, handoff: Set<String>): Map<NavSource, SourceStatus> = NavSource.entries.associateWith { s ->
    val servers = c.navServers()
    val routerUrl = (servers.router["base_url"] as? SettingValue.Text)?.value.orEmpty()
    when {
        s == NavSource.Own && routerUrl.isBlank() -> SourceStatus(true, false, "Set up a route planner in Providers (Your servers on this screen)")
        s == NavSource.Own -> SourceStatus(true, true, "Routes from ${servers.routerId} at $routerUrl")
        s.config in handoff -> SourceStatus(true, true, "${s.label}'s guidance is mirrored to the glasses while it navigates")
        else -> SourceStatus(false, false, "${s.label} is available on Android only")
    }
}
