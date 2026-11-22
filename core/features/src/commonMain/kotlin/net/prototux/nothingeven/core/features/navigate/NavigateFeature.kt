package net.prototux.nothingeven.core.features.navigate

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.navigate.NavigationPort
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.nav.PositionSource
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Instant

/** What the platform gives Navigate. */
class NavigateDeps(
    /**
     * The live position for a `[navigation] location_source` (`auto`, `phone`, `gpsd`): Android `LocationManager`,
     * desktop gpsd. Null when the platform has none for it.
     */
    val positions: (source: String) -> PositionSource? = { null },
    /** OsmAnd, CoMaps (Android only). */
    val handoff: List<HandoffApp> = emptyList(),
    val recents: RecentStore = RecentStore.None,
    val utcOffset: (Instant) -> Duration = { Duration.ZERO },
)

/**
 * The glasses' native Navigate (D28). A trip starts from the glasses (open Navigate, pick a favourite or recent)
 * or from the phone ([navigateTo]). With `[navigation] app = "own"` we geocode (Nominatim), route (OSRM or
 * Valhalla), follow the position and draw maps from the user's tiles; with `osmand` or `comaps` that app
 * navigates and its guidance is mirrored. Providers: [net.prototux.nothingeven.core.providers.nav.NavProviders].
 * A trip of our own interrupted by a link loss is planned again from where the user is after the reconnect.
 */
class NavigateFeature(private val deps: NavigateDeps = NavigateDeps()) : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(NavigationPort)
    override val settings: SettingsSchema = NavigateConfig.schema

    private val statusState = MutableStateFlow<NavigateStatus>(NavigateStatus.Idle)
    val status: StateFlow<NavigateStatus> = statusState.asStateFlow()

    private val commands = Channel<Command>(Channel.UNLIMITED)

    @Volatile
    private var activeTrip: TripTarget? = null

    /** Navigate to an address, a place name or `lat,lon`; taken up once the glasses are connected. */
    fun navigateTo(destination: String) {
        commands.trySend(Command.Start(TripTarget.Query(destination.trim())))
    }

    fun navigateTo(target: TripTarget) {
        commands.trySend(Command.Start(target))
    }

    /** Ends the trip and closes the glasses' navigation screen (and the hand-off app's navigation, if it lets us). */
    fun stop() {
        commands.trySend(Command.Stop)
    }

    override suspend fun run(ctx: FeatureContext): Unit = coroutineScope {
        val port = ctx.port(NavigationPort) ?: return@coroutineScope
        val session = NavigateSession(port, ctx, deps, statusState, this) { activeTrip = it }
        launch { port.requests.collect { commands.send(Command.Glasses(it)) } }
        deps.handoff.forEach { app -> launch { session.mirror(app) } }
        activeTrip?.let { trip ->
            ctx.log("navigate: resuming the trip to ${trip.label}")
            session.start(trip)
        }
        for (c in commands) session.handle(c)
    }

    companion object {
        val ID = FeatureId("navigate")
    }
}
