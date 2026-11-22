package net.prototux.nothingeven.core.providers.weather

import io.ktor.client.HttpClient
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.JsonElement
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.http.arr
import net.prototux.nothingeven.core.providers.http.fetchJson
import net.prototux.nothingeven.core.providers.http.int
import net.prototux.nothingeven.core.providers.http.num
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.str
import net.prototux.nothingeven.core.providers.settings.SettingError
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

/** Where to ask for: coordinates win over [city] when both are set (v1 rule). */
data class OpenWeatherConfig(
    val baseUrl: String,
    val apiKey: String?,
    val city: String?,
    val latitude: Double?,
    val longitude: Double?,
    val lang: String,
)

/**
 * OpenWeather(-compatible) current weather, `{base}/weather?lat=&lon=|q=&appid=&units=metric&lang=`. Ported
 * from evenapp v1 `backends/Info.kt` WeatherClient; the base URL is configurable for self-hosted proxies.
 */
class OpenWeather(private val cfg: OpenWeatherConfig, private val http: HttpClient) : WeatherProvider {
    override suspend fun current(): ProviderResult<WeatherReport> {
        val where = if (cfg.latitude != null && cfg.longitude != null) {
            "lat=${cfg.latitude}&lon=${cfg.longitude}"
        } else {
            "q=${cfg.city.orEmpty().encodeURLParameter()}"
        }
        val key = cfg.apiKey?.let { "&appid=${it.encodeURLParameter()}" }.orEmpty()
        val url = "${cfg.baseUrl.trimEnd('/')}/weather?$where&units=metric&lang=${cfg.lang.encodeURLParameter()}$key"
        return when (val r = http.fetchJson(url)) {
            is ProviderResult.Failed -> r
            is ProviderResult.Ok -> parse(r.value)
        }
    }

    private fun parse(root: JsonElement): ProviderResult<WeatherReport> {
        val o = root.obj() ?: return bad("not an object")
        val temp = o["main"].obj()?.get("temp").num() ?: return bad("no main.temp")
        val wx = o["weather"].arr()?.firstOrNull().obj()
        val condition = wx?.get("id").int()?.let(WeatherCodes::openWeather) ?: WeatherCondition.Unknown
        return ProviderResult.Ok(
            WeatherReport(
                temperatureC = temp,
                condition = condition,
                night = WeatherCodes.openWeatherNight(wx?.get("icon").str().orEmpty()),
                description = wx?.get("description").str().orEmpty(),
                location = o["name"].str()?.takeIf { it.isNotBlank() } ?: cfg.city,
            ),
        )
    }

    private fun bad(what: String) = ProviderResult.Failed(ProviderError.BadResponse("openweather: $what"))
}

object OpenWeatherFactory : ProviderFactory<OpenWeatherConfig, WeatherProvider> {
    override val kind: ProviderKind<WeatherProvider> = WeatherProvider
    override val id = "openweather"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField(
                "base_url", SettingType.Url, "Server",
                default = SettingValue.Text("https://api.openweathermap.org/data/2.5"),
            ),
            SettingField("api_key", SettingType.Secret, "API key", help = "Not needed by some self-hosted proxies"),
            SettingField("city", SettingType.Text, "City"),
            SettingField("lat", SettingType.Real, "Latitude", range = -90.0..90.0),
            SettingField("lon", SettingType.Real, "Longitude", range = -180.0..180.0),
            SettingField("lang", SettingType.Text, "Language", default = SettingValue.Text("en")),
        ),
        checks = listOf(::locationGiven),
    )

    override fun config(values: SettingValues) = OpenWeatherConfig(
        baseUrl = values.text("base_url"),
        apiKey = values.textOrNull("api_key")?.takeIf { it.isNotBlank() },
        city = values.textOrNull("city")?.takeIf { it.isNotBlank() },
        latitude = values.realOrNull("lat"),
        longitude = values.realOrNull("lon"),
        lang = values.text("lang"),
    )

    override fun create(cfg: OpenWeatherConfig, http: HttpFactory): WeatherProvider =
        OpenWeather(cfg, http.client(FeatureId("provider:weather/$id")))

    private fun locationGiven(v: SettingValues): SettingError? {
        val coords = v.realOrNull("lat") != null && v.realOrNull("lon") != null
        val city = !v.textOrNull("city").isNullOrBlank()
        return if (coords || city) null else SettingError("city", "Set a city, or both latitude and longitude")
    }
}
