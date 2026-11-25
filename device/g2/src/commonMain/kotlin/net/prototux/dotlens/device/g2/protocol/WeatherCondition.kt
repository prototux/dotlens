package net.prototux.nothingeven.device.g2.protocol

import g2.dashboard.WeatherType

/**
 * Maps a provider's condition text to the status-bar icon (`WeatherType`, `PROTOCOL_NATIVE.md` §2.2). Accepts
 * the enum names without the `WEATHER_` prefix in any case, with spaces or dashes ("heavy rain", "Freezing-Rain"),
 * plus a few common synonyms; anything else is [WeatherType.WEATHER_UNKNOWN]. Which glyph each value draws is
 * unverified on hardware.
 */
object WeatherCondition {
    private val SYNONYMS = mapOf(
        "clear" to WeatherType.WEATHER_SUNNY,
        "sun" to WeatherType.WEATHER_SUNNY,
        "cloudy" to WeatherType.WEATHER_CLOUDS,
        "overcast" to WeatherType.WEATHER_CLOUDS,
        "showers" to WeatherType.WEATHER_RAIN,
        "haze" to WeatherType.WEATHER_MIST,
        "sleet" to WeatherType.WEATHER_FREEZING_RAIN,
        // The enum's own spelling is SQUAILS.
        "squalls" to WeatherType.WEATHER_SQUAILS,
        "clear_night" to WeatherType.WEATHER_NIGHT,
    )

    private val BY_NAME: Map<String, WeatherType> =
        WeatherType.entries.associateBy { it.name.removePrefix("WEATHER_").lowercase() } + SYNONYMS

    fun typeOf(condition: String): WeatherType {
        val key = condition.trim().lowercase().replace(SEPARATORS, "_")
        return BY_NAME[key] ?: WeatherType.WEATHER_UNKNOWN
    }

    private val SEPARATORS = Regex("[\\s-]+")
}
