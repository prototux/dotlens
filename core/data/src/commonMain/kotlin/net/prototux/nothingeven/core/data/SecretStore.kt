package net.prototux.nothingeven.core.data

/**
 * API keys and tokens, kept out of `config.toml`. Implementations live in :platform (Android Keystore,
 * desktop Secret Service with the encrypted-file fallback of decision D9).
 */
interface SecretStore {
    /** The value, or null when absent or when the store cannot be read right now (logged by the store). */
    suspend fun get(key: String): String?

    /**
     * Like [get], but null only when the store knows there is no such secret: throws
     * [SecretStoreUnavailableException] when it cannot tell (keyring locked, passphrase declined, I/O error). For
     * callers that would otherwise replace a secret they merely failed to read, like the lapin identity.
     * The default suits stores that always answer (in memory).
     */
    suspend fun read(key: String): String? = get(key)

    suspend fun put(key: String, value: String)
    suspend fun delete(key: String)
}

/** The store could not say whether a secret exists; nothing was read. */
class SecretStoreUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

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

    /** The Even login/`API-Auth` token for firmware checks, captured by the user (decision D35, docs/FIRMWARE-API.md). */
    const val FIRMWARE_EVEN_TOKEN = "firmware.even_token"

    /** The Even request-signing key extracted from the official app (`EvenSignature`, docs/FIRMWARE-API.md); never shipped. */
    const val FIRMWARE_SIGN_KEY = "firmware.sign_key"

    /**
     * D55: the private calendar and feed links (ICS, RSS), one JSON object of config path to links
     * ([net.prototux.nothingeven.core.data.config.PrivateLinks]); config.toml holds none.
     */
    const val PRIVATE_LINKS = "config.private_links"

    /** Every key above (the debug bundle masks their values). */
    val ALL: List<String> = listOf(
        WEATHER_API_KEY, LLM_API_KEY, STT_API_KEY, TTS_API_KEY, TRANSLATE_API_KEY, SEARCH_API_KEY, LAPIN_TOKEN,
        FIRMWARE_EVEN_TOKEN, FIRMWARE_SIGN_KEY, PRIVATE_LINKS,
    )

    /** The key of an OpenAI-compatible section's API key (`llm` -> `llm.api_key`). */
    fun apiKey(section: String): String = "$section.api_key"

    /** A provider's secret field that is not a section's API key (decision I48): `providers.<kind>.<id>.<field>`. */
    fun provider(kind: String, id: String, field: String): String = "providers.$kind.$id.$field"
}
