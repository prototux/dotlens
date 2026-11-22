package net.prototux.nothingeven.core.providers.nav

import io.ktor.client.HttpClient
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.JsonElement
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.arr
import net.prototux.nothingeven.core.providers.http.fetchJson
import net.prototux.nothingeven.core.providers.http.num
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.str
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

data class NominatimConfig(val baseUrl: String, val userAgent: String)

/**
 * Nominatim `/search?format=jsonv2` (nominatim.org/release-docs/latest/api/Search). A typed `lat,lon` is
 * answered without a request. Ported from evenapp v1 `backends/routing.py` `Router.geocode`, including its
 * ±0.3° viewbox around the user. The public server's usage policy wants a real User-Agent and at most one
 * request a second; one search per destination stays well under that.
 */
class NominatimGeocoder(private val cfg: NominatimConfig, private val http: HttpClient) : GeocoderProvider {
    override suspend fun search(query: String, near: LatLon?, limit: Int): ProviderResult<List<Place>> {
        val q = query.trim()
        if (q.isEmpty()) return ProviderResult.Ok(emptyList())
        LatLon.parse(q)?.let { return ProviderResult.Ok(listOf(Place(q, it))) }
        val url = buildString {
            append(cfg.baseUrl.trimEnd('/')).append("/search?format=jsonv2&limit=").append(limit)
            append("&q=").append(q.encodeURLParameter())
            near?.let {
                val box = "${it.lon - VIEWBOX_DEG},${it.lat + VIEWBOX_DEG},${it.lon + VIEWBOX_DEG},${it.lat - VIEWBOX_DEG}"
                append("&viewbox=").append(box.encodeURLParameter())
            }
        }
        return when (val r = http.fetchJson(url)) {
            is ProviderResult.Failed -> r
            is ProviderResult.Ok -> parse(r.value, q)
        }
    }

    private fun parse(root: JsonElement, query: String): ProviderResult<List<Place>> {
        val hits = root.arr() ?: return ProviderResult.Failed(ProviderError.BadResponse("nominatim: not a result list"))
        val places = hits.mapNotNull { hit ->
            val o = hit.obj() ?: return@mapNotNull null
            val lat = o["lat"].num() ?: return@mapNotNull null
            val lon = o["lon"].num() ?: return@mapNotNull null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@mapNotNull null
            Place(o["display_name"].str() ?: query, LatLon(lat, lon))
        }
        return ProviderResult.Ok(places)
    }

    private companion object {
        const val VIEWBOX_DEG = 0.3
    }
}

object NominatimFactory : ProviderFactory<NominatimConfig, GeocoderProvider> {
    /** The public instance; its policy (operations.osmfoundation.org/policies/nominatim) allows light use. */
    const val PUBLIC_URL = "https://nominatim.openstreetmap.org"

    override val kind: ProviderKind<GeocoderProvider> = GeocoderProvider
    override val id = "nominatim"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("base_url", SettingType.Url, "Server", default = SettingValue.Text(PUBLIC_URL)),
            SettingField("user_agent", SettingType.Text, "User-Agent", default = SettingValue.Text(NavUserAgent.DEFAULT)),
        ),
    )

    override fun config(values: SettingValues) = NominatimConfig(values.text("base_url"), values.text("user_agent"))

    override fun create(cfg: NominatimConfig, http: HttpFactory): GeocoderProvider =
        NominatimGeocoder(cfg, http.client(FeatureId("provider:geocoder/$id")) { NavUserAgent.install(this, cfg.userAgent) })
}
