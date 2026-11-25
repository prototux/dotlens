package net.prototux.nothingeven.core.providers

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.weather.OpenMeteoConfig
import net.prototux.nothingeven.core.providers.weather.OpenMeteoFactory
import net.prototux.nothingeven.core.providers.weather.OpenWeatherConfig
import net.prototux.nothingeven.core.providers.weather.OpenWeatherFactory
import net.prototux.nothingeven.core.providers.weather.WeatherCondition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class WeatherProvidersTest {
    private val meteoCfg = OpenMeteoConfig("https://meteo.home.example/", 48.85, 2.35, "Paris")
    private val owmCfg = OpenWeatherConfig("https://api.openweathermap.org/data/2.5", "s3cret", "Lyon", 45.76, 4.84, "fr")

    @Test
    fun openMeteoAsksForCurrentCelsiusAtTheConfiguredServer() = runTest {
        val http = MockHttp {
            respondJson("""{"current":{"time":"2026-11-22T10:00","temperature_2m":12.3,"weather_code":3,"is_day":0}}""")
        }
        val report = OpenMeteoFactory.create(meteoCfg, http).current().ok().value

        val url = http.requests.single().url
        assertEquals("meteo.home.example", url.host)
        assertEquals("/v1/forecast", url.encodedPath)
        assertEquals("48.85", url.parameters["latitude"])
        assertEquals("2.35", url.parameters["longitude"])
        assertEquals("celsius", url.parameters["temperature_unit"])
        assertTrue("weather_code" in url.parameters["current"].orEmpty())
        assertEquals(12.3, report.temperatureC)
        assertEquals(WeatherCondition.Clouds, report.condition)
        assertTrue(report.night)
        assertEquals("Paris", report.location)
    }

    @Test
    fun openMeteoWithoutTemperatureIsABadResponse() = runTest {
        val http = MockHttp { respondJson("""{"current":{"weather_code":"x"}}""") }
        assertIs<ProviderError.BadResponse>(OpenMeteoFactory.create(meteoCfg, http).current().failed())
    }

    @Test
    fun openWeatherPrefersCoordinatesAndSendsTheKeyInMetric() = runTest {
        val http = MockHttp {
            respondJson("""{"name":"Lyon","main":{"temp":"7.5"},"weather":[{"id":502,"icon":"10d","description":"forte pluie"}]}""")
        }
        val report = OpenWeatherFactory.create(owmCfg, http).current().ok().value

        val url = http.requests.single().url
        assertEquals("/data/2.5/weather", url.encodedPath)
        assertEquals("45.76", url.parameters["lat"])
        assertEquals(null, url.parameters["q"])
        assertEquals("s3cret", url.parameters["appid"])
        assertEquals("metric", url.parameters["units"])
        assertEquals("fr", url.parameters["lang"])
        assertEquals(7.5, report.temperatureC)
        assertEquals(WeatherCondition.HeavyRain, report.condition)
        assertFalse(report.night)
        assertEquals("forte pluie", report.description)
    }

    @Test
    fun openWeatherByCityEncodesTheName() = runTest {
        val http = MockHttp { respondJson("""{"main":{"temp":30},"weather":[{"id":800,"icon":"01n"}]}""") }
        val cfg = owmCfg.copy(apiKey = null, city = "São Paulo", latitude = null, longitude = null)
        val report = OpenWeatherFactory.create(cfg, http).current().ok().value

        val url = http.requests.single().url
        assertEquals("São Paulo", url.parameters["q"])
        assertEquals(null, url.parameters["appid"])
        assertEquals(WeatherCondition.Clear, report.condition)
        assertTrue(report.night)
        assertEquals("São Paulo", report.location)
    }

    @Test
    fun anHttpErrorKeepsItsStatus() = runTest {
        val http = MockHttp { respondJson("""{"cod":401}""", HttpStatusCode.Unauthorized) }
        assertEquals(401, assertIs<ProviderError.Http>(OpenWeatherFactory.create(owmCfg, http).current().failed()).status)
    }

    @Test
    fun aNetworkErrorNeverCarriesTheApiKey() = runTest {
        val http = MockHttp { error("connect failed to https://api.openweathermap.org/data/2.5/weather?appid=s3cret") }
        val error = assertIs<ProviderError.Network>(OpenWeatherFactory.create(owmCfg, http).current().failed())
        assertFalse("s3cret" in error.message, error.message)
        assertTrue(error.message.startsWith("https://api.openweathermap.org: "), error.message)
    }

    @Test
    fun openWeatherNeedsACityOrBothCoordinates() {
        val onlyLat = mapOf("lat" to SettingValue.Real(1.0))
        assertIs<SchemaResult.Invalid>(OpenWeatherFactory.schema.resolve(onlyLat))
        assertIs<SchemaResult.Valid>(OpenWeatherFactory.schema.resolve(mapOf("city" to SettingValue.Text("Lyon"))))
    }
}
