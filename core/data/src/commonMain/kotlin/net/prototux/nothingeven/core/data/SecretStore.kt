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
    const val LLM_API_KEY = "llm.api_key"
    const val STT_API_KEY = "stt.api_key"
    const val TTS_API_KEY = "tts.api_key"
    const val TRANSLATE_API_KEY = "translate.api_key"
    const val SEARCH_API_KEY = "search.api_key"

    /** The lapin device identity token (decision D9; v1 kept it in `lapin.json`). */
    const val LAPIN_TOKEN = "lapin.token"

    /** The key of an OpenAI-compatible section's API key (`llm` -> `llm.api_key`). */
    fun apiKey(section: String): String = "$section.api_key"
}
