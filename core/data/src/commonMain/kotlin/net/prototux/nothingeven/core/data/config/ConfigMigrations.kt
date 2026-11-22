package net.prototux.nothingeven.core.data.config

/**
 * Upgrades a config read from an older `schema_version` to [AppConfig.SCHEMA_VERSION], one step per version.
 * Each step gets the old file already decoded into today's [AppConfig] (keys added since then hold their
 * defaults) and fixes what the old version meant differently. A future step that changes a key's type must
 * work on the TOML text instead, since the old value would not decode.
 */
internal object ConfigMigrations {
    const val OLDEST = 1

    /** Step `n` turns a schema-n config into schema n+1. */
    private val steps: Map<Int, (AppConfig) -> AppConfig> = mapOf(
        1 to ::from1,
        2 to ProvidersMigration::from2,
    )

    fun upgrade(config: AppConfig, from: Int): AppConfig {
        require(from in OLDEST..AppConfig.SCHEMA_VERSION) { "no migration from schema_version $from" }
        return (from until AppConfig.SCHEMA_VERSION)
            .fold(config) { c, version -> steps.getValue(version)(c) }
            .copy(schemaVersion = AppConfig.SCHEMA_VERSION)
    }

    /**
     * Schema 1 knew only OpenWeatherMap (v1's weather client) and wrote its URL as the default `base_url`;
     * schema 2 adds `weather.provider` with Open-Meteo as the default, so a schema-1 file keeps meaning OWM.
     */
    private fun from1(c: AppConfig): AppConfig = c.copy(
        weather = c.weather.copy(
            provider = "openweathermap",
            baseUrl = c.weather.baseUrl.takeUnless { it == SCHEMA1_WEATHER_URL }.orEmpty(),
        ),
    )

    private const val SCHEMA1_WEATHER_URL = "https://api.openweathermap.org/data/2.5"
}
