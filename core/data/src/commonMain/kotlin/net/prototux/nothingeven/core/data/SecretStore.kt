package net.prototux.nothingeven.core.data

/**
 * API keys and tokens, kept out of `config.toml`. Implementations live in :platform (Android Keystore,
 * desktop Secret Service with the encrypted-file fallback of decision D9).
 */
interface SecretStore {
    suspend fun get(key: String): String?
    suspend fun put(key: String, value: String)
    suspend fun delete(key: String)
}

/** Keys of the secrets this app stores; named `section.key` after the config key they replace. */
object SecretKeys {
    const val WEATHER_API_KEY = "weather.api_key"
}
