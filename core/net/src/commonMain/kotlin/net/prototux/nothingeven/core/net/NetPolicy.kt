package net.prototux.nothingeven.core.net

enum class Verdict { Allow, BlockedEvenCloud, BlockedOffline, BlockedCleartext }

/**
 * What the user allows; built from the `[even_cloud]` and `[network]` config sections.
 *
 * An Even host is reachable only when [evenCloud] is on **and** the calling feature is in
 * [evenCloudFeatures]: turning the master switch on alone opens nothing.
 */
data class NetSettings(
    val evenCloud: Boolean = false,
    val evenCloudFeatures: Set<FeatureId> = emptySet(),
    /** No egress except loopback (a local model server keeps working). */
    val offline: Boolean = false,
    /** Hosts that may be reached over `http://` or `ws://` (decision D9: user-listed hosts only). */
    val cleartextHosts: Set<String> = emptySet(),
    /**
     * A single, user-confirmed exception (decision D35): the named [ScopedGrant.hosts] are reachable by
     * [ScopedGrant.feature] even with the Even cloud off. Whoever sets it owns clearing it; it is meant to
     * be live only for the duration of one confirmed request (the firmware download), so that no other
     * feature, host or later request rides on the same grant.
     */
    val scopedGrant: ScopedGrant? = null,
)

/**
 * A caller-confirmed allowance of specific Even hosts for one feature, with the Even master switch off
 * (decision D35, the firmware download gate). It does not relax offline mode or the cleartext rule.
 */
data class ScopedGrant(val feature: FeatureId, val hosts: Set<String>) {
    private val normalised: Set<String> = hosts.map(Hosts::normalise).toSet()

    /** True when [host] (already normalised) is granted to [feature]. */
    internal fun grants(feature: FeatureId, host: String): Boolean =
        feature == this.feature && host in normalised
}

/**
 * Decides every connection the app makes. Pure apart from [reverseLookup]; [settings] is read on each
 * call so a config change applies to the next request.
 *
 * [reverseLookup] maps an IP literal to its PTR name (or null). It is only consulted for IP literals
 * when the Even cloud is closed to the feature, and a failed lookup allows the request: a LAN server
 * addressed by IP must keep working, and an Even address without an Even PTR name cannot be recognised
 * here anyway (the OS-level filter of PLAN §2.4 is the layer for that).
 */
class NetPolicy(
    private val settings: () -> NetSettings,
    private val reverseLookup: (ipLiteral: String) -> String?,
) {
    fun decide(host: String, feature: FeatureId): Verdict {
        val h = Hosts.normalise(host)
        val s = settings()
        val evenOpen = s.evenCloud && feature in s.evenCloudFeatures
        // A confirmed grant opens only its named hosts for its feature; it never relaxes offline or cleartext.
        val granted = s.scopedGrant?.grants(feature, h) == true
        return when {
            !evenOpen && !granted && EvenCloud.matches(h) -> Verdict.BlockedEvenCloud
            // Before the reverse lookup: offline mode must not send PTR queries either.
            s.offline && !Hosts.isLoopback(h) -> Verdict.BlockedOffline
            !evenOpen && !granted && Hosts.isIpLiteral(h) && !Hosts.isLoopback(h) && reversesToEven(h) -> Verdict.BlockedEvenCloud
            else -> Verdict.Allow
        }
    }

    /** [decide] plus the cleartext rule, for a request whose scheme is known. */
    fun decide(host: String, feature: FeatureId, secure: Boolean): Verdict {
        val verdict = decide(host, feature)
        return when {
            verdict != Verdict.Allow -> verdict
            secure || allowsCleartext(host) -> Verdict.Allow
            else -> Verdict.BlockedCleartext
        }
    }

    fun allowsCleartext(host: String): Boolean {
        val h = Hosts.normalise(host)
        return settings().cleartextHosts.any { Hosts.normalise(it) == h }
    }

    private fun reversesToEven(ip: String): Boolean {
        val name = try {
            reverseLookup(ip)
        } catch (e: Exception) {
            null
        }
        return name != null && EvenCloud.matches(name)
    }
}
