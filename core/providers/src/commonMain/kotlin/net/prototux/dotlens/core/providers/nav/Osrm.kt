package net.prototux.nothingeven.core.providers.nav

import io.ktor.client.HttpClient
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.arr
import net.prototux.nothingeven.core.providers.http.fetchJson
import net.prototux.nothingeven.core.providers.http.int
import net.prototux.nothingeven.core.providers.http.num
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.str
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

data class OsrmConfig(val baseUrl: String, val userAgent: String)

/**
 * OSRM `/route/v1/{profile}/{lon,lat;lon,lat}?steps=true&geometries=geojson&overview=full`
 * (project-osrm.org/docs/v5.24.0/api). Ported from evenapp v1 `backends/routing.py` `Router._osrm`. Profile
 * names are the OSRM demo server's (`foot`, `bike`, `driving`); a self-hosted server serves the profile it was
 * built with under whatever name, so a mismatch shows as an error from the server.
 */
class OsrmRouter(private val cfg: OsrmConfig, private val http: HttpClient) : RouterProvider {
    override suspend fun route(from: LatLon, to: LatLon, profile: TravelProfile): ProviderResult<Route> {
        val url = "${cfg.baseUrl.trimEnd('/')}/route/v1/${profileName(profile)}/" +
            "${from.lon},${from.lat};${to.lon},${to.lat}?steps=true&geometries=geojson&overview=full"
        return when (val r = http.fetchJson(url)) {
            is ProviderResult.Failed -> r
            is ProviderResult.Ok -> parse(r.value)
        }
    }

    private fun parse(root: JsonElement): ProviderResult<Route> {
        val o = root.obj() ?: return bad("not an object")
        val code = o["code"].str()
        if (code != "Ok") return bad("${o["message"].str() ?: code ?: "no code"}")
        val route = o["routes"].arr()?.firstOrNull().obj() ?: return bad("no route")
        val points = route["geometry"].obj()?.get("coordinates").arr()?.mapNotNull { lonLat(it) }.orEmpty()
        if (points.size < 2) return bad("no geometry")
        val steps = route["legs"].arr().orEmpty().flatMap { leg -> leg.obj()?.get("steps").arr().orEmpty() }
            .mapNotNull { it.obj()?.let(::step) }
        if (steps.isEmpty()) return bad("no steps")
        val distance = route["distance"].num() ?: return bad("no distance")
        val duration = route["duration"].num() ?: return bad("no duration")
        return ProviderResult.Ok(Route(Polyline(points), steps, distance, duration))
    }

    private fun step(st: JsonObject): RouteStep? {
        val m = st["maneuver"].obj() ?: return null
        val location = lonLat(m["location"]) ?: return null
        val type = m["type"].str().orEmpty()
        val modifier = m["modifier"].str().orEmpty()
        val name = st["name"].str().orEmpty()
        val exit = m["exit"].int()
        return RouteStep(
            instruction = OsrmText.instruction(type, modifier, name, m["bearing_after"].num() ?: 0.0, exit),
            type = type, modifier = modifier, street = name, location = location,
            distance = st["distance"].num() ?: 0.0, duration = st["duration"].num() ?: 0.0, exit = exit,
        )
    }

    private fun lonLat(e: JsonElement?): LatLon? {
        val a = e.arr() ?: return null
        val lon = a.getOrNull(0).num() ?: return null
        val lat = a.getOrNull(1).num() ?: return null
        return if (lat in -90.0..90.0 && lon in -180.0..180.0) LatLon(lat, lon) else null
    }

    private fun bad(what: String) = ProviderResult.Failed(ProviderError.BadResponse("osrm: $what"))

    private fun profileName(p: TravelProfile) = when (p) {
        TravelProfile.Foot -> "foot"
        TravelProfile.Bike -> "bike"
        TravelProfile.Car -> "driving"
    }
}

object OsrmFactory : ProviderFactory<OsrmConfig, RouterProvider> {
    /** v1's default; the demo server is for testing only (github.com/Project-OSRM/osrm-backend/wiki/Demo-server). */
    const val DEMO_URL = "https://router.project-osrm.org"

    override val kind: ProviderKind<RouterProvider> = RouterProvider
    override val id = "osrm"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("base_url", SettingType.Url, "Server", default = SettingValue.Text(DEMO_URL)),
            SettingField("user_agent", SettingType.Text, "User-Agent", default = SettingValue.Text(NavUserAgent.DEFAULT)),
        ),
    )

    override fun config(values: SettingValues) = OsrmConfig(values.text("base_url"), values.text("user_agent"))

    override fun create(cfg: OsrmConfig, http: HttpFactory): RouterProvider =
        OsrmRouter(cfg, http.client(FeatureId("provider:router/$id")) { NavUserAgent.install(this, cfg.userAgent) })
}
