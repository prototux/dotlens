package net.prototux.nothingeven.core.features.navigate

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.navigate.Destination
import net.prototux.nothingeven.core.device.navigate.Gray4Image
import net.prototux.nothingeven.core.device.navigate.Guidance
import net.prototux.nothingeven.core.device.navigate.MapSize
import net.prototux.nothingeven.core.device.navigate.NavigationPort
import net.prototux.nothingeven.core.device.navigate.NavigationRequest
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.nav.Fix
import net.prototux.nothingeven.core.providers.nav.GeocoderProvider
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.Place
import net.prototux.nothingeven.core.providers.nav.Polyline
import net.prototux.nothingeven.core.providers.nav.PositionSource
import net.prototux.nothingeven.core.providers.nav.RasterTile
import net.prototux.nothingeven.core.providers.nav.Route
import net.prototux.nothingeven.core.providers.nav.RouteStep
import net.prototux.nothingeven.core.providers.nav.RouterProvider
import net.prototux.nothingeven.core.providers.nav.TravelProfile
import net.prototux.nothingeven.core.providers.nav.MapTileProvider

/** An L-shaped walk: 111 m north from [A] to [B], then 112 m east to [C]. */
object TestRoute {
    val A = LatLon(48.0, 2.0)
    val B = LatLon(48.001, 2.0)
    val C = LatLon(48.001, 2.0015)

    val route = Route(
        Polyline(listOf(A, B, C)),
        listOf(
            RouteStep("Head north onto Rue A", "depart", "", "Rue A", A, 111.0, 80.0),
            RouteStep("Turn right onto Rue B", "turn", "right", "Rue B", B, 112.0, 80.0),
            RouteStep("Arrive at destination", "arrive", "", "Rue B", C, 0.0, 0.0),
        ),
        distance = 223.0,
        duration = 160.0,
    )

    /** From [from] straight to [C]. */
    fun direct(from: LatLon) = Route(
        Polyline(listOf(from, C)),
        listOf(RouteStep("Head south", "depart", "", "", from, 0.0, 0.0), RouteStep("Arrive at destination", "arrive", "", "", C, 0.0, 0.0)),
        distance = 150.0,
        duration = 100.0,
    )
}

/** Fixes taken one by one across every flow it hands out, like one GPS track across a reroute. */
class FakeTrack(fixes: List<LatLon>) : PositionSource {
    private val left = ArrayDeque(fixes)

    override fun fixes(): Flow<Fix> = flow {
        while (left.isNotEmpty()) emit(Fix(left.removeFirst(), speed = 1.5))
    }
}

class FakeRouter(var answer: (LatLon, LatLon) -> ProviderResult<Route> = { from, _ -> ProviderResult.Ok(TestRoute.direct(from)) }) : RouterProvider {
    val calls = mutableListOf<Pair<LatLon, LatLon>>()

    override suspend fun route(from: LatLon, to: LatLon, profile: TravelProfile): ProviderResult<Route> {
        calls += from to to
        return answer(from, to)
    }
}

class FakeGeocoder(private val places: Map<String, Place> = emptyMap()) : GeocoderProvider {
    val queries = mutableListOf<String>()

    override suspend fun search(query: String, near: LatLon?, limit: Int): ProviderResult<List<Place>> {
        queries += query
        return ProviderResult.Ok(listOfNotNull(places[query]))
    }
}

/** 256 px tiles of vertical stripes: background 200, "roads" 255 every 32 px ([flat]: background only). */
class StripeTiles(private val failing: Boolean = false, private val flat: Boolean = false) : MapTileProvider {
    var fetched = 0
    override val attribution = "test"
    override val tileSize = 256

    override suspend fun tile(z: Int, x: Int, y: Int): ProviderResult<RasterTile> {
        if (failing) return ProviderResult.Failed(ProviderError.Network("down"))
        fetched++
        return ProviderResult.Ok(RasterTile(256, 256, ByteArray(256 * 256) { i -> (if (!flat && (i % 256) % 32 < 4) 255 else 200).toByte() }))
    }
}

class FakeNavigationPort : NavigationPort {
    val requestFlow = MutableSharedFlow<NavigationRequest>(extraBufferCapacity = 16)
    override val requests: Flow<NavigationRequest> = requestFlow
    override val miniMapSize = MapSize(120, 120)
    override val overviewMapSize = MapSize(400, 240)

    /** Every call by name, in order. */
    val calls = mutableListOf<String>()
    val guidance = mutableListOf<Guidance>()
    val errors = mutableListOf<String>()
    val lists = mutableListOf<List<Destination>>()
    val miniMaps = mutableListOf<Pair<Gray4Image, Int>>()
    val overviews = mutableListOf<Gray4Image>()

    override suspend fun start() = ok("start")
    override suspend fun guidance(g: Guidance) = ok("guidance").also { guidance += g }
    override suspend fun miniMap(map: Gray4Image, rotationDeg: Int) = ok("mini").also { miniMaps += map to rotationDeg }
    override suspend fun overviewMap(map: Gray4Image) = ok("overview").also { overviews += map }
    override suspend fun recalculating() = ok("recalculating")
    override suspend fun arrived() = ok("arrived")
    override suspend fun error(message: String) = ok("error").also { errors += message }
    override suspend fun destinations(list: List<Destination>) = ok("destinations").also { lists += list }
    override suspend fun stop() = ok("stop")

    private fun ok(call: String): PortResult {
        calls += call
        return PortResult.Ok
    }
}
