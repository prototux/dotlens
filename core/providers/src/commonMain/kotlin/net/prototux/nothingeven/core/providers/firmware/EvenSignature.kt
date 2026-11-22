package net.prototux.nothingeven.core.providers.firmware

/**
 * The HMAC primitive the Even request signature needs. The algorithm around it (below) is pure, so it is
 * modelled in common and tested with a known vector; only this one step needs a platform crypto library
 * (javax.crypto.Mac on both targets, [JdkHmac]).
 */
fun interface Hmac {
    /** Lower-level: HMAC-SHA256 of [message] under [key] (both the raw UTF-8 bytes), base64 (standard, padded). */
    fun sha256Base64(key: ByteArray, message: ByteArray): String
}

/**
 * The inputs the official app feeds to `SignatureUtil.calculateSignature` (recovered from libapp.so 2.4.1;
 * the same function and key are in 2.3.x). See docs/FIRMWARE-API.md §3 for the recovery notes.
 *
 * [method] is the HTTP verb; [query] the request's query parameters (including the signing params `authv=2`
 * and `nonce`, the device `common` string, `token`, `region`, `user-agent` and `request-id`); [body] the
 * request body for a POST/PUT/PATCH (empty for a GET). [scalars] are the extra scalar components the app
 * passes positionally (the request path, the auth token and the per-request nonce material); each is included
 * verbatim when non-empty.
 */
data class EvenSignatureInput(
    val method: String,
    val query: Map<String, String>,
    val body: String = "",
    val scalars: List<String> = emptyList(),
)

/**
 * Even's request signing (`EvenSignature` / `authv=2`), re-implemented from the decompiled
 * `SignatureUtil.calculateSignature` of the 2.4.1 app.
 *
 * The canonical message is the **sorted** list of these components, joined by `"\n"`:
 *  - the HTTP method;
 *  - each non-empty [EvenSignatureInput.scalars] value;
 *  - the query parameters as sorted `key=value` pairs joined by `"&"` (when there are any);
 *  - the body, **only** for POST/PUT/PATCH.
 *
 * The signature is `base64(HMAC_SHA256(key = utf8(signKey), message = utf8(canonical)))` and is sent as the
 * `sign` query parameter. [signKey] is the 64-character hex string embedded in the official app; it is a
 * fixed app secret, not derived from the user, so it must never be committed (decision D35): the caller
 * loads it from the user's [EvenFirmwareAccount] provider (D46: pasted, kept in the secret store).
 */
class EvenSignature(private val signKey: String, private val hmac: Hmac) {
    /** The `sign` value for [input]. */
    fun sign(input: EvenSignatureInput): String =
        hmac.sha256Base64(signKey.encodeToByteArray(), canonical(input).encodeToByteArray())

    /** The canonical pre-HMAC message, exposed for testing the algorithm independently of the HMAC. */
    fun canonical(input: EvenSignatureInput): String = canonicalOf(input)

    companion object {
        private val BODY_METHODS = setOf("POST", "PUT", "PATCH")

        /** Pure construction of the canonical message; see the class KDoc. */
        fun canonicalOf(input: EvenSignatureInput): String {
            val components = buildList {
                add(input.method)
                for (scalar in input.scalars) if (scalar.isNotEmpty()) add(scalar)
                // An empty query adds no empty line (unverified: every firmware request has a query, C17).
                if (input.query.isNotEmpty()) add(input.query.keys.sorted().joinToString("&") { "$it=${input.query.getValue(it)}" })
                if (input.method.uppercase() in BODY_METHODS && input.body.isNotEmpty()) add(input.body)
            }
            return components.sorted().joinToString("\n")
        }
    }
}
