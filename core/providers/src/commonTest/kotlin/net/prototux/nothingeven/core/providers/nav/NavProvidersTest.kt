package net.prototux.nothingeven.core.providers.nav

import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.BuildResult
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.MockHttp
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.failed
import net.prototux.nothingeven.core.providers.ok
import net.prototux.nothingeven.core.providers.respondJson
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class NavProvidersTest {
    private val ua = "test-agent/1"

    @Test
    fun nominatimSearchesNearTheUserAndSendsTheUserAgent() = runTest {
        val http = MockHttp {
            respondJson("""[{"display_name":"Tour Eiffel, Paris","lat":"48.8582","lon":"2.2945"},{"lat":"x"}]""")
        }
        val g = NominatimFactory.create(NominatimConfig("https://geo.example.org/", ua), http)

        val places = g.search("tour eiffel", near = LatLon(48.85, 2.35), limit = 3).ok().value

        assertEquals(listOf(Place("Tour Eiffel, Paris", LatLon(48.8582, 2.2945))), places)
        val req = http.requests.single()
        assertEquals("/search", req.url.encodedPath)
        assertEquals("tour eiffel", req.url.parameters["q"])
        assertEquals("3", req.url.parameters["limit"])
        val box = req.url.parameters["viewbox"]!!.split(',').map { it.toDouble() }
        listOf(2.05, 49.15, 2.65, 48.55).zip(box).forEach { (want, got) -> assertTrue(abs(want - got) < 1e-9, "$box") }
        assertEquals(ua, req.headers[HttpHeaders.UserAgent])
        assertEquals(listOf("provider:geocoder/nominatim"), http.callers)
    }

    @Test
    fun aTypedPositionNeedsNoGeocoder() = runTest {
        val http = MockHttp { error("no request expected") }
        val g = NominatimFactory.create(NominatimConfig("https://geo.example.org", ua), http)
        assertEquals(LatLon(48.85, 2.35), g.search(" 48.85, 2.35 ").ok().value.single().position)
    }

    @Test
    fun osrmStepsComeWithInstructionsAndTheGeoJsonLine() = runTest {
        val http = MockHttp { respondJson(OSRM_ROUTE) }
        val r = OsrmFactory.create(OsrmConfig("https://osrm.example.org", ua), http)

        val route = r.route(LatLon(48.0, 2.0), LatLon(48.001, 2.001), TravelProfile.Foot).ok().value

        val path = http.requests.single().url.encodedPath.replace("%3B", ";").replace("%2C", ",")
        assertEquals("/route/v1/foot/2.0,48.0;2.001,48.001", path)
        assertEquals("true", http.requests.single().url.parameters["steps"])
        assertEquals(3, route.line.points.size)
        assertEquals(listOf("depart", "turn", "arrive"), route.steps.map { it.type })
        assertEquals("Head north onto Rue A", route.steps[0].instruction)
        assertEquals("Turn right onto Rue B", route.steps[1].instruction)
        assertEquals("right", route.steps[1].modifier)
        assertEquals(220.0, route.distance)
        assertTrue(abs(route.stepPositions[1] - route.line.cumulative[1]) < 0.5)
    }

    @Test
    fun anOsrmErrorCodeIsABadResponse() = runTest {
        val http = MockHttp { respondJson("""{"code":"NoRoute","message":"Impossible route between points"}""") }
        val e = OsrmFactory.create(OsrmConfig("https://osrm.example.org", ua), http)
            .route(LatLon(0.0, 0.0), LatLon(1.0, 1.0), TravelProfile.Car).failed()
        assertIs<ProviderError.BadResponse>(e)
        assertTrue("Impossible route" in e.message)
    }

    @Test
    fun valhallaPostsTheCostingAndMapsManeuversToOsrmTypes() = runTest {
        var body = ""
        val http = MockHttp { req ->
            assertEquals(HttpMethod.Post, req.method)
            body = req.body.toByteArray().decodeToString()
            respondJson(VALHALLA_ROUTE)
        }
        val r = ValhallaFactory.create(ValhallaConfig("https://valhalla.example.org", ua), http)

        val route = r.route(LatLon(3.85, -12.02), LatLon(4.3252, -12.6453), TravelProfile.Bike).ok().value

        assertTrue("\"costing\":\"bicycle\"" in body, body)
        assertEquals(LatLon(3.85, -12.02), route.line.points.first())
        assertEquals(LatLon(4.3252, -12.6453), route.line.points.last())
        assertEquals(listOf("depart" to "", "turn" to "left", "arrive" to ""), route.steps.map { it.type to it.modifier })
        assertEquals("Main St, B12", route.steps[1].street)
        assertEquals(LatLon(4.07, -12.095), route.steps[1].location)
        assertEquals(1500.0, route.distance)
    }

    @Test
    fun polylineDecodesGooglesExample() {
        assertEquals(
            listOf(LatLon(38.5, -120.2), LatLon(40.7, -120.95), LatLon(43.252, -126.453)),
            Polyline6.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", precision = 5),
        )
    }

    @Test
    fun tilesComeFromTheTemplateAndAreCached() = runTest {
        val http = MockHttp { respond(byteArrayOf(1, 2, 3), HttpStatusCode.OK) }
        val tiles = RasterTiles(RasterTilesConfig("https://t.example.org/{z}/{x}/{y}.png", "© test"), http.client("t"), FakeDecoder)

        val t = tiles.tile(17, 66_000, 45_000).ok().value
        tiles.tile(17, 66_000, 45_000).ok()

        assertEquals(256, t.width)
        assertEquals(1, http.requests.size)
        assertEquals("/17/66000/45000.png", http.requests.single().url.encodedPath)
        assertIs<ProviderError.BadResponse>(tiles.tile(1, 2, 0).failed())
    }

    @Test
    fun osmTilesStopAtTheRateCapAndResumeAMinuteLater() = runTest {
        val time = TestTimeSource()
        val http = MockHttp { respond(byteArrayOf(1), HttpStatusCode.OK) }
        val tiles = RasterTiles(RasterTilesConfig(NavProviders.OSM_TILES, NavProviders.OSM_ATTRIBUTION, perMinute = 2), http.client("t"), FakeDecoder, time)

        tiles.tile(10, 1, 1).ok()
        tiles.tile(10, 1, 2).ok()
        val capped = tiles.tile(10, 1, 3).failed()
        assertTrue("rate cap" in capped.message)
        // Cached tiles do not count.
        tiles.tile(10, 1, 1).ok()
        time += 1.minutes + 1.seconds
        tiles.tile(10, 1, 3).ok()
        assertEquals(3, http.requests.size)
    }

    @Test
    fun theOwnTileServerFallsBackToOsmWithItsAttribution() = runTest {
        val own = FixedTiles("© mine", ok = false)
        val osm = FixedTiles(NavProviders.OSM_ATTRIBUTION, ok = true)
        val tiles = FallbackTiles(own, osm)

        tiles.tile(12, 1, 1).ok()
        assertEquals(NavProviders.OSM_ATTRIBUTION, tiles.attribution)
        own.ok = true
        tiles.tile(12, 1, 1).ok()
        assertEquals("© mine", tiles.attribution)
    }

    @Test
    fun theServersPickValhallaAndLeaveTilesOutWithoutADecoder() {
        val http = MockHttp { error("no request") }
        val set = NavProviders.build(NavServers(routerId = "valhalla"), http, decoder = null)
        assertIs<ValhallaRouter>(set.first(RouterProvider))
        assertIs<NominatimGeocoder>(set.first(GeocoderProvider))
        assertNull(set.first(MapTileProvider))
        val own = NavServers(tiles = mapOf("url" to SettingValue.Text("https://t.example.org/{z}/{x}/{y}.png")))
        assertIs<FallbackTiles>(NavProviders.build(own, http, FakeDecoder).first(MapTileProvider))
        assertNull(NavProviders.build(own, http, FakeDecoder, maps = false).first(MapTileProvider), "both maps off")
        val noFallback = own.copy(tiles = own.tiles + ("osm_fallback" to SettingValue.Flag(false)))
        assertIs<RasterTiles>(NavProviders.build(noFallback, http, FakeDecoder).first(MapTileProvider))
    }

    @Test
    fun aTileTemplateWithoutPlaceholdersIsRefusedAndTheServerIsTestedWithoutADecoder() = runTest {
        val bad = MapTilesFactory().build(mapOf("url" to SettingValue.Text("https://t.example.org/tile.png")), MockHttp { error("no request") })
        assertIs<BuildResult.Invalid>(bad)
        val http = MockHttp { respond(byteArrayOf(1, 2, 3), HttpStatusCode.OK) }
        val tiles = assertIs<BuildResult.Built<MapTileProvider>>(
            MapTilesFactory().build(mapOf("url" to SettingValue.Text("https://t.example.org/{z}/{x}/{y}.png")), http),
        ).provider
        assertTrue((tiles as ConnectionTest).testConnection().ok().value.contains("tile 0/0/0, 3 B"))
        assertEquals("https://t.example.org/0/0/0.png", http.requests.single().url.toString())
        assertIs<ProviderError.Source>(tiles.tile(1, 0, 0).failed(), "no decoder: nothing can be drawn")
    }

    @Test
    fun gpsdTpvReportsWithAFixBecomeFixes() {
        val fix = GpsdPositions.parseTpv("""{"class":"TPV","mode":3,"lat":48.85,"lon":2.35,"speed":1.2,"track":90.5,"eph":4}""")
        assertEquals(Fix(LatLon(48.85, 2.35), speed = 1.2, bearing = 90.5, accuracy = 4.0), fix)
        assertNull(GpsdPositions.parseTpv("""{"class":"TPV","mode":1,"lat":48.85,"lon":2.35}"""))
        assertNull(GpsdPositions.parseTpv("""{"class":"SKY","satellites":[]}"""))
        assertNull(GpsdPositions.parseTpv("not json"))
    }

    @Test
    fun lumaWeightsColoursAndPutsTransparencyOverWhite() {
        assertEquals(255, Luma.of(0xFFFFFFFF.toInt()))
        assertEquals(0, Luma.of(0xFF000000.toInt()))
        assertEquals(255, Luma.of(0x00000000))
        assertEquals(149, Luma.of(0xFF00FF00.toInt()))
    }

    private object FakeDecoder : TileDecoder {
        override fun decode(bytes: ByteArray) = RasterTile(256, 256, ByteArray(256 * 256))
    }

    private class FixedTiles(override val attribution: String, var ok: Boolean) : MapTileProvider {
        override val tileSize = 256

        override suspend fun tile(z: Int, x: Int, y: Int): ProviderResult<RasterTile> =
            if (ok) ProviderResult.Ok(RasterTile(1, 1, byteArrayOf(0))) else ProviderResult.Failed(ProviderError.Network("down"))
    }

    private companion object {
        val OSRM_ROUTE = """
            {"code":"Ok","routes":[{"distance":220.0,"duration":160.0,
              "geometry":{"type":"LineString","coordinates":[[2.0,48.0],[2.0,48.001],[2.001,48.001]]},
              "legs":[{"steps":[
                {"name":"Rue A","distance":111,"duration":80,"maneuver":{"type":"depart","bearing_after":0,"location":[2.0,48.0]}},
                {"name":"Rue B","distance":109,"duration":80,"maneuver":{"type":"turn","modifier":"right","location":[2.0,48.001]}},
                {"name":"Rue B","distance":0,"duration":0,"maneuver":{"type":"arrive","location":[2.001,48.001]}}
              ]}]}]}
        """.trimIndent()

        /** Shape: Google's example string decoded at precision 6. */
        val VALHALLA_ROUTE = """
            {"trip":{"summary":{"length":1.5,"time":300},"legs":[{"shape":"_p~iF~ps|U_ulLnnqC_mqNvxq`@","maneuvers":[
              {"type":1,"instruction":"Bike north.","length":0.5,"time":100,"begin_shape_index":0},
              {"type":15,"instruction":"Turn left onto Main St.","street_names":["Main St","B12"],"length":1.0,"time":200,"begin_shape_index":1},
              {"type":4,"instruction":"You have arrived.","length":0,"time":0,"begin_shape_index":2}
            ]}]}}
        """.trimIndent()
    }
}
