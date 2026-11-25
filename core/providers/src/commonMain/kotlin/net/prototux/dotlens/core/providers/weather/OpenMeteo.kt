package net.prototux.nothingeven.core.providers.weather

import io.ktor.client.HttpClient
import kotlinx.serialization.json.JsonElement
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.http.fetchJson
import net.prototux.nothingeven.core.providers.http.int
import net.prototux.nothingeven.core.providers.http.num
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

data class OpenMeteoConfig(val baseUrl: String, val latitude: Double, val longitude: Double, val locationName: String?)

/**
 * Open-Meteo `/v1/forecast` current conditions (open-meteo.com/en/docs). The same API is served by a
 * self-hosted open-meteo instance, hence the configurable base URL. No key, no account.
 */
class OpenMeteoWeather(private val cfg: OpenMeteoConfig, private val http: HttpClient) : WeatherProvider {
    override suspend fun current(): ProviderResult<WeatherReport> {
        val url = "${cfg.baseUrl.trimEnd('/')}/v1/forecast?latitude=${cfg.latitude}&longitude=${cfg.longitude}" +
            "&current=temperature_2m,weather_code,is_day&temperature_unit=celsius"
        return when (val r = http.fetchJson(url)) {
            is ProviderResult.Failed -> r
            is ProviderResult.Ok -> parse(r.value)
        }
    }

    private fun parse(root: JsonElement): ProviderResult<WeatherReport> {
        val current = root.obj()?.get("current").obj() ?: return bad("no 'current' object")
        val temp = current["temperature_2m"].num() ?: return bad("no current.temperature_2m")
        val code = current["weather_code"].int()
        val isDay = current["is_day"].int()
        val condition = code?.let(WeatherCodes::wmo) ?: WeatherCondition.Unknown
        return ProviderResult.Ok(
            WeatherReport(
                temperatureC = temp,
                condition = condition,
                night = isDay == 0,
                description = condition.name,
                location = cfg.locationName,
            ),
        )
    }

    private fun bad(what: String) = ProviderResult.Failed(ProviderError.BadResponse("open-meteo: $what"))
}

object OpenMeteoFactory : ProviderFactory<OpenMeteoConfig, WeatherProvider> {
    override val kind: ProviderKind<WeatherProvider> = WeatherProvider
    override val id = "open_meteo"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("base_url", SettingType.Url, "Server", default = SettingValue.Text("https://api.open-meteo.com")),
            SettingField("latitude", SettingType.Real, "Latitude", required = true, range = -90.0..90.0),
            SettingField("longitude", SettingType.Real, "Longitude", required = true, range = -180.0..180.0),
            SettingField("location_name", SettingType.Text, "Place name", help = "Shown next to the temperature"),
        ),
    )

    override fun config(values: SettingValues) = OpenMeteoConfig(
        baseUrl = values.text("base_url"),
        latitude = values.real("latitude"),
        longitude = values.real("longitude"),
        locationName = values.textOrNull("location_name")?.takeIf { it.isNotBlank() },
    )

    override fun create(cfg: OpenMeteoConfig, http: HttpFactory): WeatherProvider =
        OpenMeteoWeather(cfg, http.client(FeatureId("provider:weather/$id")))
}
