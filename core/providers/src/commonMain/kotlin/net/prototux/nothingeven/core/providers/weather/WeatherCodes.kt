package net.prototux.nothingeven.core.providers.weather

import net.prototux.nothingeven.core.providers.weather.WeatherCondition as W

/** Maps provider condition codes to [WeatherCondition]. */
internal object WeatherCodes {
    /** OpenWeather condition id (openweathermap.org/weather-conditions). Ported from evenapp v1 `protocol/Native.kt` openweatherType. */
    fun openWeather(id: Int): W = when {
        id in 200..299 -> if (id in THUNDER_ONLY) W.Thunder else W.Thunderstorm
        id in 300..399 -> if (id in HEAVY_DRIZZLE) W.HeavyDrizzle else W.Drizzle
        id == 511 -> W.FreezingRain
        id in 500..599 -> if (id in HEAVY_RAIN) W.HeavyRain else W.Rain
        id in 600..699 -> W.Snow
        id == 741 -> W.Fog
        id in DUST -> W.Dust
        id == 771 -> W.Squalls
        id == 781 -> W.Tornado
        id in 700..799 -> W.Mist
        id == 800 -> W.Clear
        id in 801..899 -> W.Clouds
        else -> W.Unknown
    }

    /** OpenWeather icons end in `n` at night (`01n`). */
    fun openWeatherNight(icon: String): Boolean = icon.endsWith("n")

    /**
     * WMO 4677 weather interpretation codes as Open-Meteo documents them (open-meteo.com/en/docs, "WMO Weather
     * interpretation codes"). 1 "mainly clear" counts as clear; showers count as rain/snow.
     */
    fun wmo(code: Int): W = when (code) {
        0, 1 -> W.Clear
        2, 3 -> W.Clouds
        45, 48 -> W.Fog
        51, 53 -> W.Drizzle
        55 -> W.HeavyDrizzle
        56, 57, 66, 67 -> W.FreezingRain
        61, 63, 80, 81 -> W.Rain
        65, 82 -> W.HeavyRain
        71, 73, 75, 77, 85, 86 -> W.Snow
        95, 96, 99 -> W.Thunderstorm
        else -> W.Unknown
    }

    private val THUNDER_ONLY = setOf(210, 211, 212, 221)
    private val HEAVY_DRIZZLE = setOf(302, 312, 314)
    private val HEAVY_RAIN = setOf(502, 503, 504, 522, 531)
    private val DUST = setOf(731, 751, 761, 762)
}
