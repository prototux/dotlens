package net.prototux.nothingeven.core.net

/** Host-name helpers shared by the policy and its hooks. */
internal object Hosts {
    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    /** Lower case, no IPv6 brackets, no trailing root dot: the form every comparison uses. */
    fun normalise(host: String): String =
        host.trim().lowercase().removePrefix("[").removeSuffix("]").trimEnd('.')

    /** Takes a [normalise]d host. An IPv6 literal is the only host form with a colon. */
    fun isIpLiteral(host: String): Boolean = IPV4.matches(host) || ':' in host

    /** Takes a [normalise]d host. */
    fun isLoopback(host: String): Boolean =
        host == "localhost" || host.endsWith(".localhost") ||
            (IPV4.matches(host) && host.startsWith("127.")) ||
            host == "::1" || host == "0:0:0:0:0:0:0:1"
}
