package net.prototux.nothingeven.core.providers.firmware

/**
 * The Even-account material the firmware check needs, both captured by the user and held in the secret store
 * (never in config, decision D35): the `API-Auth` login [token] and the request-signing [signKey]. Either may
 * be absent; the client then reports what is missing rather than sending an unsigned or unauthenticated request.
 *
 * The caller resolves these from [net.prototux.nothingeven.core.data.SecretStore] once per operation; see
 * docs/FIRMWARE-API.md §3 for how to extract the signing key and §6 for how to capture the token.
 */
class FirmwareCredentials(
    private val token: String?,
    signKey: String?,
    private val hmac: Hmac,
) {
    private val signer: EvenSignature? = signKey?.takeIf { it.isNotBlank() }?.let { EvenSignature(it, hmac) }

    /** The signer, or null when no signing key is configured. */
    fun signer(): EvenSignature? = signer

    /** The `API-Auth` token, or null when none is configured. */
    fun token(): String? = token?.takeIf { it.isNotBlank() }

    /**
     * What the user still has to provide, in plain words for the screen (no internal names), for a "signing
     * unknown" report. The secret-store keys are `SecretKeys.FIRMWARE_SIGN_KEY` and `FIRMWARE_EVEN_TOKEN`.
     */
    fun missing(): List<String> = buildList {
        if (token() == null) add("your Even login token")
        if (signer == null) add("the firmware signing key")
    }
}

/**
 * Per-request material the signature and the `common` header need. The app derives these from the device and
 * app environment (recovered from `_newNonce`, `_buildCommon`, `_currentAppUserAgent`, `_currentRegion`); this
 * app supplies its own values. A [FirmwareRequestContext] is produced fresh for each request (new [nonce],
 * new [requestId], current timestamp inside [commonHeader]).
 */
interface FirmwareRequestContext {
    /** 16 random bytes as 32 lower-case hex chars (`_newNonce`). */
    val nonce: String

    /** A unique id for the request (`_newRequestId`). */
    val requestId: String

    /** The `user-agent` query value the app sends (`_currentAppUserAgent`). */
    val userAgent: String

    /** The region tag, or null when unset (`_currentRegion`). */
    val region: String?

    /**
     * The `common` query value: url-encoded `key=value&…` of the device and app context, including a current
     * `ts` (ISO-8601 UTC) and the firmware versions from [state] (recovered from `_buildCommon`/
     * `_encodeCommonHeader`; see docs/FIRMWARE-API.md §4 for the full key list).
     */
    fun commonHeader(state: FirmwareDeviceState): String
}
