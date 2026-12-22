package net.prototux.dotlens.core.data.debug

/**
 * Masks secrets in text that leaves the device (the debug bundle, D43), in two independent ways:
 * - by value: every one of [secrets] (the stored API keys, tokens, passwords) wherever it appears;
 * - by shape: credentials in URLs (`user:pass@`, `?token=`/`?key=`...), `Bearer` tokens, and in a TOML config
 *   ([config]) the value of any key that names a secret (`password`, `*_token`, `api_key`...), including
 *   `key=value` items inside arrays such as `[providers] values`; and every URL under a key that holds
 *   capability links ([isLinkName]: private calendar links, feeds) cut down to `scheme://host/<redacted>`, since
 *   their token (and often the account's e-mail) is in the path.
 * Bluetooth addresses are masked too: they identify the user's devices.
 * Values shorter than [MIN_SECRET] characters are not matched by value (masking every "1" would destroy the
 * logs); the shape rules still apply to them.
 */
class Redaction(secrets: Collection<String>) {
    /** Each secret as written and as TOML or JSON escape it (a `"` or `\\` in a password). */
    private val values = secrets.filter { it.length >= MIN_SECRET }
        .flatMap { listOf(it, it.replace("\\", "\\\\").replace("\"", "\\\"")) }
        .distinct().sortedByDescending { it.length }

    /** [text] with every secret value and credential-shaped part masked. */
    fun text(text: String): String {
        var out = text
        for (v in values) out = out.replace(v, MASK)
        out = URL_USERINFO.replace(out) { "${it.groupValues[1]}$MASK@" }
        out = SECRET_PARAM.replace(out) { "${it.groupValues[1]}$MASK" }
        out = BEARER.replace(out) { "${it.groupValues[1]}$MASK" }
        out = BLUETOOTH_ADDRESS.replace(out, ADDRESS_MASK)
        return out
    }

    /**
     * A TOML document with the value of every secret-named key masked and the links of every link-named key cut
     * to their host (the caller runs [text] on it as well).
     */
    fun config(toml: String): String {
        var inLinks = false // on the continuation lines of a multi-line array under a link-named key
        return toml.lines().joinToString("\n") { line ->
            val kv = TOML_KEY_VALUE.find(line)
            val key = kv?.groupValues?.get(2)
            if (key != null) inLinks = isLinkName(key) else if (SECTION.matches(line)) inLinks = false
            val masked = when {
                key != null && isSecretName(key) -> "${kv.groupValues[1]}\"$MASK\""
                inLinks -> hostsOnly(line)
                else -> line
            }
            // `"kind.id.api_key=..."` items of a list (on this line or one of a multi-line array).
            ARRAY_ITEM.replace(masked) { m ->
                when {
                    isSecretName(m.groupValues[2]) -> "\"${m.groupValues[1]}$MASK\""
                    isLinkName(m.groupValues[2]) -> hostsOnly(m.value)
                    else -> m.value
                }
            }
        }
    }

    companion object {
        const val MASK = "<redacted>"
        const val ADDRESS_MASK = "<address>"
        const val MIN_SECRET = 4

        /** Last name segments that mean "a secret" (`caldav_password`, `lapin.token`, `api_key`...). */
        private val SECRET_WORDS = listOf(
            "password", "passwd", "passphrase", "secret", "token", "api_key", "apikey", "access_key", "private_key",
            "client_secret", "auth", "authorization", "bearer", "credentials", "cookie",
        )

        /** True for a key like `password`, `caldav_password`, `llm.api_key`, `X-Api-Key`; not `max_tokens`. */
        fun isSecretName(key: String): Boolean {
            val k = key.trim().trim('"').lowercase().replace('-', '_')
            val last = k.substringAfterLast('.')
            return SECRET_WORDS.any { w -> last == w || last.endsWith("_$w") }
        }

        /** Last name segments of keys that hold capability links (`calendar.ics_urls`, `news.rss.feeds`). */
        private val LINK_WORDS = listOf("ics_urls", "ics_url", "feeds", "feed_url", "feed_urls")

        /** True for a key holding links whose path is a secret, like `ics_urls` or `calendar.ics.ics_urls`. */
        fun isLinkName(key: String): Boolean =
            key.trim().trim('"').lowercase().replace('-', '_').substringAfterLast('.') in LINK_WORDS

        /** Every URL in [text] as `scheme://host/<redacted>` (userinfo is left for [text] to mask). */
        private fun hostsOnly(text: String): String =
            LINK.replace(text) { m -> if (m.groupValues[2].isEmpty()) m.value else "${m.groupValues[1]}/$MASK" }

        /** A URL inside a TOML or JSON string: group 1 `scheme://authority`, group 2 the rest. */
        private val LINK = Regex("""([a-zA-Z][a-zA-Z0-9+.-]*://[^/?#\s"'\\]+)([/?#][^\s"'\\]*)?""")

        /** A `[table]` or `[[array of tables]]` header. */
        private val SECTION = Regex("""^\s*\[\[?[^\]"]+]]?\s*$""")

        /** `key = value` (bare or quoted key), keeping the key and the spacing. */
        private val TOML_KEY_VALUE = Regex("""^(\s*("[^"]+"|[A-Za-z0-9_.-]+)\s*=\s*)\S.*$""")

        /** A basic string holding `name=…`: group 1 is `name=`, group 2 `name`. */
        private val ARRAY_ITEM = Regex(""""(([A-Za-z0-9_.-]+)=)(?:\\.|[^"\\])*"""")

        private val URL_USERINFO = Regex("""([a-zA-Z][a-zA-Z0-9+.-]*://)[^/\s@"']+@""")

        private val SECRET_PARAM = Regex(
            """([?&;](?:token|access_token|api_key|apikey|key|password|secret|auth|sig|signature)=)[^&\s"'#]+""",
            RegexOption.IGNORE_CASE,
        )

        /** `AA:BB:CC:DD:EE:FF`, or with `_` as in BlueZ's object paths (`dev_AA_BB_...`). */
        private val BLUETOOTH_ADDRESS = Regex("""(?<![0-9A-Fa-f][:_])(?<![0-9A-Fa-f])[0-9A-Fa-f]{2}([:_])(?:[0-9A-Fa-f]{2}\1){4}[0-9A-Fa-f]{2}(?![:_]?[0-9A-Fa-f])""")

        private val BEARER = Regex("""(Bearer\s+|Authorization:\s*Basic\s+)[A-Za-z0-9._~+/=-]{4,}""", RegexOption.IGNORE_CASE)
    }
}
