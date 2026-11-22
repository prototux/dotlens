package net.prototux.nothingeven.core.features.navigate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.navigate.NavigationPort
import net.prototux.nothingeven.core.device.navigate.NavigationRequest
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.features.evenai.LocalTime
import net.prototux.nothingeven.core.features.navigate.map.MapPainter
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.nav.GeocoderProvider
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.MapTileProvider
import net.prototux.nothingeven.core.providers.nav.Place
import net.prototux.nothingeven.core.providers.nav.PositionSource
import net.prototux.nothingeven.core.providers.nav.Route
import net.prototux.nothingeven.core.providers.nav.RouterProvider
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal sealed interface Command {
    data class Start(val target: TripTarget) : Command
    data object Stop : Command
    data class Glasses(val request: NavigationRequest) : Command
}

/**
 * One connection's worth of Navigate: answers the glasses (destination list, picks, exit), runs at most one
 * trip of our own at a time, hands trips to OsmAnd or CoMaps when `[navigation] app` says so, and mirrors their
 * guidance. [remember] keeps the trip in progress across a reconnect.
 */
internal class NavigateSession(
    private val port: NavigationPort,
    private val ctx: FeatureContext,
    private val deps: NavigateDeps,
    private val status: MutableStateFlow<NavigateStatus>,
    private val scope: CoroutineScope,
    private val remember: (TripTarget?) -> Unit,
) {
    private var trip: Job? = null
    private var destinations = Destinations(emptyList(), emptyList())
    private val local = LocalTime(deps.utcOffset)

    private fun cfg() = NavigateConfig.from(ctx.settings.value)

    suspend fun handle(c: Command) {
        when (c) {
            is Command.Start -> start(c.target)
            Command.Stop -> {
                endTrip()
                report("exit", port.stop())
                if (cfg().app != NavigateConfig.OWN) app(cfg().app)?.stop()
            }
            is Command.Glasses -> glasses(c.request)
        }
    }

    fun start(target: TripTarget) {
        trip?.cancel()
        remember(target)
        trip = scope.launch { runTrip(target) }
    }

    /**
     * Mirrors [app]'s guidance while it is the chosen app, whoever started its navigation. Its guidance is only
     * collected then: collecting binds to the app (OsmAnd) or listens for its notifications.
     */
    suspend fun mirror(app: HandoffApp) {
        ctx.settings.map { NavigateConfig.from(it).app == app.id }.distinctUntilChanged().collectLatest { chosen ->
            if (chosen) follow(app)
        }
    }

    private suspend fun follow(app: HandoffApp) {
        var screen: TripScreen? = null
        try {
            app.guidance().collect { u ->
                val s = screen ?: run {
                    if (u !is NavUpdate.Step) return@collect
                    report("start", port.start())
                    newScreen(app.id, painter = null).also { screen = it }
                }
                val end = s.show(u) ?: return@collect
                s.close()
                screen = null
                finish(end)
            }
        } finally {
            screen?.close()
        }
    }

    private suspend fun glasses(r: NavigationRequest) {
        when (r) {
            NavigationRequest.DestinationsWanted -> {
                val c = cfg()
                destinations = Destinations(c.favorites, c.recent)
                report("destination list", port.destinations(destinations.list))
            }
            is NavigationRequest.DestinationPicked -> {
                val target = destinations.target(r.index, r.name)
                if (target == null) ctx.log("navigate: the glasses picked entry ${r.index}, which we did not send") else start(target)
            }
            NavigationRequest.Exited -> {
                // The wearer left the screen: our trip ends; a hand-off app keeps navigating on the phone.
                endTrip()
                status.value = NavigateStatus.Idle
            }
            is NavigationRequest.Compass, is NavigationRequest.ViewChanged, is NavigationRequest.TravelModeWanted ->
                ctx.log("navigate: glasses $r (not acted on)")
        }
    }

    private fun endTrip() {
        trip?.cancel()
        trip = null
        remember(null)
    }

    private suspend fun runTrip(target: TripTarget) {
        val c = cfg()
        status.value = NavigateStatus.Planning(target.label)
        if (c.app != NavigateConfig.OWN) return handOff(c, target)
        // v1 opens the screen first, so a failure below is shown there.
        report("start", port.start())
        val router = ctx.providers.first(RouterProvider) ?: return fail(target, TripPlanner.ROUTING_FAILED, "no router configured")
        val planner = TripPlanner(
            ctx.providers.first(GeocoderProvider), router, livePositions(c),
            fixed = c.fixed.takeIf { c.locationSource == "fixed" || c.locationSource == "simulate" },
            originDefault = c.originDefault, fixTimeout = c.fixTimeout, profile = c.profile,
        )
        when (val plan = planner.plan(target)) {
            is TripPlanner.Plan.Failed -> fail(target, plan.reason, plan.detail)
            is TripPlanner.Plan.Ready -> {
                deps.recents.save(Destinations.remember(c.recent, target.label, plan.destination))
                val source = RoutedNavigation(
                    plan.route, plan.destination.position, router, c.profile, { route -> trackPositions(c, route, plan.origin) },
                    c.offRouteM, c.leftHandTraffic, ctx.log,
                )
                guide(target.label, source.guidance(), c)
            }
        }
    }

    private suspend fun handOff(c: NavigateConfig, target: TripTarget) {
        val app = app(c.app) ?: return fail(target, HANDOFF_FAILED, "${c.app} is not available on this device")
        val place = when (target) {
            is TripTarget.Known -> target.place
            is TripTarget.Query -> lookUp(target.text) ?: return fail(target, TripPlanner.NO_DESTINATION, "'${target.text}' not found")
        }
        deps.recents.save(Destinations.remember(c.recent, target.label, place))
        if (!app.navigate(place, c.profile)) return fail(target, HANDOFF_FAILED, "${app.id} refused the destination")
        // Its guidance arrives through [mirror].
        remember(null)
    }

    private suspend fun lookUp(q: String): Place? {
        LatLon.parse(q)?.let { return Place(q, it) }
        val r = ctx.providers.first(GeocoderProvider)?.search(q) ?: return null
        return (r as? ProviderResult.Ok)?.value?.firstOrNull()
    }

    private suspend fun guide(label: String, updates: Flow<NavUpdate>, c: NavigateConfig) {
        val screen = newScreen(label, painter(c))
        try {
            var end: TripScreen.End? = null
            updates.firstOrNull { u -> screen.show(u)?.also { end = it } != null }
            // Not in `finally`: a trip cancelled by a link loss is resumed after the reconnect.
            remember(null)
            finish(end ?: TripScreen.End.Ended)
        } finally {
            screen.close()
        }
    }

    private suspend fun finish(end: TripScreen.End) {
        when (end) {
            TripScreen.End.Arrived -> {
                delay(ARRIVAL_HOLD)
                report("exit", port.stop())
                status.value = NavigateStatus.Idle
            }
            TripScreen.End.Ended -> {
                report("exit", port.stop())
                status.value = NavigateStatus.Idle
            }
            // The error stays on the glasses until the wearer leaves.
            TripScreen.End.Failed -> {}
        }
    }

    private suspend fun fail(target: TripTarget, reason: String, detail: String) {
        ctx.log("navigate: ${target.label}: $reason ($detail)")
        report("error line", port.error(reason))
        status.value = NavigateStatus.Failed(target.label, reason, detail)
        remember(null)
    }

    private fun newScreen(label: String, painter: MapPainter?) = TripScreen(
        port, label, GuidanceFormat(cfg().imperial, local), ctx.clock, cfg().methodCode, painter, scope, status, ctx.log,
    )

    private fun painter(c: NavigateConfig): MapPainter? {
        if (!c.miniMap && !c.overviewMap) return null
        val tiles = ctx.providers.first(MapTileProvider) ?: return null
        return MapPainter(tiles, port, ctx.timeSource, c.mapZoom, c.miniMap, c.overviewMap, c.rotateOnPhone, ctx.log)
    }

    /** The platform's live position for the configured source, for the start of a trip. */
    private fun livePositions(c: NavigateConfig): PositionSource? = when (c.locationSource) {
        "fixed" -> null
        "simulate" -> deps.positions("auto")
        else -> deps.positions(c.locationSource)
    }

    /** What moves the user along [route]. */
    private fun trackPositions(c: NavigateConfig, route: Route, origin: LatLon): PositionSource = when (c.locationSource) {
        "simulate" -> SimulatedWalk(route, c.simulateSpeed)
        "fixed" -> FixedPosition(c.fixed ?: origin)
        else -> livePositions(c) ?: FixedPosition(origin).also { ctx.log("navigate: no live position here, guidance stays at the start") }
    }

    private fun app(id: String): HandoffApp? = deps.handoff.firstOrNull { it.id == id }

    private fun report(what: String, r: PortResult) {
        if (r != PortResult.Ok) ctx.log("navigate: $what $r")
    }

    companion object {
        /** How long the arrival screen stays before the phone closes Navigate. Ours. */
        val ARRIVAL_HOLD: Duration = 10.seconds

        const val HANDOFF_FAILED = "Navigation app unavailable"
    }
}
