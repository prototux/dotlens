package net.prototux.nothingeven.ui.model

import net.prototux.nothingeven.core.data.config.isCleartextHost

/**
 * `[network]` as the screens edit it: the hosts reached over plain HTTP besides those of the `http://` and `ws://`
 * URLs the user entered (D9: user-listed hosts; D52: shown and edited in Settings > Network and on the fields).
 */
data class NetworkSettings(val cleartextHosts: List<String> = emptyList()) {
    fun lists(host: String): Boolean = cleartextHosts.any { Cleartext.normalise(it) == Cleartext.normalise(host) }

    fun withHost(host: String): NetworkSettings = if (lists(host)) this else copy(cleartextHosts = cleartextHosts + Cleartext.normalise(host))

    fun withoutHost(host: String): NetworkSettings = copy(cleartextHosts = cleartextHosts.filterNot { Cleartext.normalise(it) == Cleartext.normalise(host) })
}

/** Why one host may be reached over plain HTTP; both can hold. */
data class CleartextHost(val host: String, val listed: Boolean, val entered: Boolean)

/** A field's plain-HTTP host as the provider forms show it. */
enum class CleartextState {
    /** In Settings > Network's list; removable there or on the field. */
    Listed,

    /** Allowed because the user entered this `http://` URL (and saved it). */
    Entered,

    /** Typed but not saved yet: allowed once saved. */
    Unsaved,

    /** Neither listed nor counted as entered (a test of a draft, a value the policy does not read): Allow adds it. */
    NotAllowed,
}

object Cleartext {
    /** One plain sentence for Settings > Network and the fields. */
    const val EXPLANATION = "Plain HTTP is not encrypted: anyone on the network between this device and the server " +
        "can read or change what is sent, API keys included. Use it only for servers on your own network."

    /** The host of an `http://` or `ws://` URL, normalised (lower case, IPv6 without brackets); null for anything else. */
    fun hostOf(url: String): String? {
        val u = url.trim()
        val scheme = listOf("http://", "ws://").firstOrNull { u.startsWith(it, ignoreCase = true) } ?: return null
        val authority = u.substring(scheme.length).substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        val host = if (authority.startsWith('[')) authority.substringBefore(']').removePrefix("[") else authority.substringBefore(':')
        return normalise(host).takeIf { it.isNotEmpty() }
    }

    /** As NetPolicy compares hosts (core:net `Hosts.normalise`, internal there): lower case, no brackets, no final dot. */
    fun normalise(host: String): String = host.trim().lowercase().removePrefix("[").removeSuffix("]").trimEnd('.')

    /** In a policy refusal of a plain-HTTP host ([net.prototux.nothingeven.ui.graph.ProviderConfig.policyRefusal]). */
    const val NOT_ALLOWED = "is reached over plain HTTP and is not allowed"

    /** A test or refusal message that says a plain-HTTP host was blocked (the policy's or the HTTP client's wording). */
    fun isBlocked(message: String?): Boolean = message != null && (NOT_ALLOWED in message || "BlockedCleartext" in message)

    /** Why [text] cannot be added to the list, or null; the same rule as config.toml's `[network] cleartext_hosts`. */
    fun problem(text: String): String? {
        val t = text.trim()
        return when {
            t.isEmpty() -> "Enter a host name or an IP address"
            "://" in t || '/' in t -> "Only the host: no http://, port or path"
            !isCleartextHost(t) -> "Not a host name or an IP address"
            else -> null
        }
    }
}

/** The hosts of the `http://` and `ws://` URLs among [AppSettings.userUrls], the ones the policy allows as entered. */
fun AppSettings.enteredCleartextHosts(): Set<String> = userUrls().mapNotNullTo(mutableSetOf(), Cleartext::hostOf)

/** Every host this app may reach over plain HTTP, sorted, with why. */
fun AppSettings.cleartextHosts(): List<CleartextHost> {
    val entered = enteredCleartextHosts()
    val listed = network.cleartextHosts.map(Cleartext::normalise).toSet()
    return (listed + entered).sorted().map { CleartextHost(it, listed = it in listed, entered = it in entered) }
}

fun AppSettings.allowingCleartext(host: String): AppSettings = copy(network = network.withHost(host))

fun AppSettings.withoutCleartext(host: String): AppSettings = copy(network = network.withoutHost(host))

/** [host]'s state for a field whose value is saved ([saved]) or a draft. */
fun AppSettings.cleartextState(host: String, saved: Boolean): CleartextState = when {
    network.lists(host) -> CleartextState.Listed
    !saved -> CleartextState.Unsaved
    Cleartext.normalise(host) in enteredCleartextHosts() -> CleartextState.Entered
    else -> CleartextState.NotAllowed
}
