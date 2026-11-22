package net.prototux.nothingeven.core.providers.nav

import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.arr
import net.prototux.nothingeven.core.providers.http.guarded
import net.prototux.nothingeven.core.providers.http.httpError
import net.prototux.nothingeven.core.providers.http.int
import net.prototux.nothingeven.core.providers.http.num
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.parseJson
import net.prototux.nothingeven.core.providers.http.redact
import net.prototux.nothingeven.core.providers.http.str
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

data class ValhallaConfig(val baseUrl: String, val userAgent: String)

/**
 * Valhalla `POST /route` (valhalla.github.io/valhalla/api/turn-by-turn/api-reference): shapes are polyline6,
 * lengths in kilometres. Ported from evenapp v1 `backends/routing.py` `Router._valhalla`; maneuver types are
 * mapped onto OSRM's vocabulary by [ValhallaManeuvers].
 */
class ValhallaRouter(private val cfg: ValhallaConfig, private val http: HttpClient) : RouterProvider {
    override suspend fun route(from: LatLon, to: LatLon, profile: TravelProfile): ProviderResult<Route> {
        val url = cfg.baseUrl.trimEnd('/') + "/route"
        val body = buildJsonObject {
            putJsonArray("locations") {
                add(buildJsonObject { put("lat", from.lat); put("lon", from.lon) })
                add(buildJsonObject { put("lat", to.lat); put("lon", to.lon) })
            }
            put("costing", costing(profile))
            putJsonObject("directions_options") { put("units", "kilometers") }
        }
        return guarded(redact(url)) {
            val response = http.post(url) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
            if (!response.status.isSuccess()) return@guarded response.httpError()
            parse(parseJson(response.bodyAsText()))
        }
    }

    private fun parse(root: JsonElement): ProviderResult<Route> {
        val trip = root.obj()?.get("trip").obj() ?: return bad("no trip")
        val points = mutableListOf<LatLon>()
        val steps = mutableListOf<RouteStep>()
        for (leg in trip["legs"].arr().orEmpty().mapNotNull { it.obj() }) {
            val shape = Polyline6.decode(leg["shape"].str() ?: return bad("leg without shape"))
            if (shape.isEmpty()) return bad("empty shape")
            points += shape
            leg["maneuvers"].arr().orEmpty().mapNotNull { it.obj() }.forEach { steps += step(it, shape) }
        }
        if (points.size < 2) return bad("no geometry")
        if (steps.isEmpty()) return bad("no maneuvers")
        val summary = trip["summary"].obj() ?: return bad("no summary")
        val km = summary["length"].num() ?: return bad("no length")
        val s = summary["time"].num() ?: return bad("no time")
        return ProviderResult.Ok(Route(Polyline(points), steps, km * METRES_PER_KM, s))
    }

    private fun step(m: JsonObject, shape: List<LatLon>): RouteStep {
        val (type, modifier) = ValhallaManeuvers.osrm(m["type"].int() ?: 0)
        val begin = (m["begin_shape_index"].int() ?: 0).coerceIn(0, shape.size - 1)
        return RouteStep(
            instruction = m["instruction"].str().orEmpty(),
            type = type, modifier = modifier,
            street = m["street_names"].arr().orEmpty().mapNotNull { it.str() }.joinToString(", "),
            location = shape[begin],
            distance = (m["length"].num() ?: 0.0) * METRES_PER_KM,
            duration = m["time"].num() ?: 0.0,
            exit = m["roundabout_exit_count"].int(),
        )
    }

    private fun bad(what: String) = ProviderResult.Failed(ProviderError.BadResponse("valhalla: $what"))

    private fun costing(p: TravelProfile) = when (p) {
        TravelProfile.Foot -> "pedestrian"
        TravelProfile.Bike -> "bicycle"
        TravelProfile.Car -> "auto"
    }

    private companion object {
        const val METRES_PER_KM = 1000.0
    }
}

/**
 * Valhalla `maneuver.type` (its `DirectionsLeg_Maneuver_Type`) as OSRM type and modifier. v1's table plus the
 * ramp, merge, fork and roundabout-enter types; anything else is a plain turn.
 */
internal object ValhallaManeuvers {
    private val TABLE: Map<Int, Pair<String, String>> = mapOf(
        1 to ("depart" to ""), 2 to ("depart" to "right"), 3 to ("depart" to "left"),
        4 to ("arrive" to ""), 5 to ("arrive" to "right"), 6 to ("arrive" to "left"),
        7 to ("new name" to ""), 8 to ("continue" to "straight"),
        9 to ("turn" to "slight right"), 10 to ("turn" to "right"), 11 to ("turn" to "sharp right"),
        12 to ("turn" to "uturn"), 13 to ("turn" to "uturn"),
        14 to ("turn" to "sharp left"), 15 to ("turn" to "left"), 16 to ("turn" to "slight left"),
        17 to ("on ramp" to "straight"), 18 to ("on ramp" to "right"), 19 to ("on ramp" to "left"),
        20 to ("off ramp" to "right"), 21 to ("off ramp" to "left"),
        22 to ("continue" to "straight"), 23 to ("fork" to "right"), 24 to ("fork" to "left"),
        25 to ("merge" to ""), 26 to ("roundabout" to "right"), 27 to ("exit roundabout" to "right"),
        37 to ("merge" to "right"), 38 to ("merge" to "left"),
    )

    fun osrm(type: Int): Pair<String, String> = TABLE[type] ?: ("turn" to "")
}

/** Google's encoded polyline at precision 6, as Valhalla writes shapes. Ported from evenapp v1 `_decode_polyline`. */
internal object Polyline6 {
    fun decode(s: String, precision: Int = 6): List<LatLon> {
        val factor = (1..precision).fold(1.0) { acc, _ -> acc * 10 }
        val out = mutableListOf<LatLon>()
        var i = 0
        var lat = 0L
        var lon = 0L
        while (i < s.length) {
            val dLat = next(s, i).also { i = it.second }.first ?: return out
            val dLon = next(s, i).also { i = it.second }.first ?: return out
            lat += dLat
            lon += dLon
            val la = lat / factor
            val lo = lon / factor
            if (la !in -90.0..90.0 || lo !in -180.0..180.0) return out
            out += LatLon(la, lo)
        }
        return out
    }

    /** One zig-zag varint from [start]: the value (null when the string ends mid-number) and the next index. */
    private fun next(s: String, start: Int): Pair<Long?, Int> {
        var i = start
        var shift = 0
        var result = 0L
        while (true) {
            if (i >= s.length) return null to i
            val b = s[i++].code - 63
            result = result or ((b and 0x1F).toLong() shl shift)
            shift += 5
            if (b < 0x20) break
        }
        val v = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        return v to i
    }
}

object ValhallaFactory : ProviderFactory<ValhallaConfig, RouterProvider> {
    /** FOSSGIS's public instance (valhalla1.openstreetmap.de), light use only; self-hosting is the point (D28). */
    const val PUBLIC_URL = "https://valhalla1.openstreetmap.de"

    override val kind: ProviderKind<RouterProvider> = RouterProvider
    override val id = "valhalla"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("base_url", SettingType.Url, "Server", default = SettingValue.Text(PUBLIC_URL)),
            SettingField("user_agent", SettingType.Text, "User-Agent", default = SettingValue.Text(NavUserAgent.DEFAULT)),
        ),
    )

    override fun config(values: SettingValues) = ValhallaConfig(values.text("base_url"), values.text("user_agent"))

    override fun create(cfg: ValhallaConfig, http: HttpFactory): RouterProvider =
        ValhallaRouter(cfg, http.client(FeatureId("provider:router/$id")) { NavUserAgent.install(this, cfg.userAgent) })
}
