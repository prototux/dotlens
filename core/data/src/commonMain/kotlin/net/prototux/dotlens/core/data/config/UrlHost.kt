package net.prototux.dotlens.core.data.config

/**
 * Where a URL really goes: the one host parser of every check that decides on a host. It ends the authority where the
 * HTTP client does (Ktor: `/`, `\`, `?`, `#`), so `https://evil\@good/` is "evil" here too, not "good".
 */
data class UrlHost(
    /** Lower case. */
    val scheme: String,
    /** Lower case, IPv6 without brackets, no final dot. */
    val host: String,
) {
    /** `https` or `wss`. */
    val secure: Boolean get() = scheme == "https" || scheme == "wss"

    companion object {
        /** Null for a text that is no `scheme://host...`. */
        fun of(text: String): UrlHost? {
            val t = text.trim()
            val scheme = t.substringBefore("://", "").lowercase()
            if (scheme.isEmpty() || scheme.any { !it.isLetter() }) return null
            val rest = t.substringAfter("://")
            val end = rest.indexOfAny(charArrayOf('/', '\\', '?', '#')).let { if (it < 0) rest.length else it }
            val authority = rest.substring(0, end).substringAfterLast('@')
            val host = if (authority.startsWith('[')) authority.substringBefore(']').removePrefix("[") else authority.substringBefore(':')
            return host.lowercase().trimEnd('.').takeIf { it.isNotEmpty() }?.let { UrlHost(scheme, it) }
        }
    }
}
