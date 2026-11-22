package net.prototux.nothingeven.core.providers.weather

import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult

/**
 * Weather categories, one per G2 dashboard `WeatherType` (`PROTOCOL_NATIVE.md` §2.2), so a driver maps them
 * one to one; night is a flag because only clear skies have a night icon there.
 */
enum class WeatherCondition {
    Unknown, Clear, Clouds, Drizzle, HeavyDrizzle, Rain, HeavyRain, Thunderstorm, Thunder, Snow, Mist, Fog, Dust,
    Squalls, Tornado, FreezingRain,
}

data class WeatherReport(
    val temperatureC: Double,
    val condition: WeatherCondition,
    val night: Boolean,
    /** The provider's own text ("light rain"), in the configured language where it has one. */
    val description: String,
    val location: String?,
)

interface WeatherProvider : Provider {
    suspend fun current(): ProviderResult<WeatherReport>

    companion object Kind : ProviderKind<WeatherProvider>("weather")
}
