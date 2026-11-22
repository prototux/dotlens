package net.prototux.nothingeven.core.net

/**
 * Even Realities' servers, refused unless the user turns the Even cloud on (PLAN §2.4, decision D8).
 *
 * Not listed on purpose: `*.ts.net` (the user's own Tailscale) and `api.mapbox.com` (we never call it;
 * blocking it would hide a bug rather than prevent one).
 */
object EvenCloud {
    /** Every host equal to or under one of these is Even's, including subdomains added later. */
    val domainSuffixes: List<String> = listOf(
        "evenrealities.com",
        "even-realities.com",
        "evenreal.co",
        "evenis.co",
        "ev3n.co",
    )

    /**
     * Even's own tailnet machines for EvenWorkspace/BYOA, matched by exact name so that the rest of
     * `*.ts.net` stays open (SP/apk/DELTA_2.3.2_2.4.1.md §6, "Hosts -- new").
     */
    val tailnetHosts: List<String> = listOf(
        "evenmacbook-pro.tailea7187.ts.net",
        "evenworkspace-cloud.tailea7187.ts.net",
    )

    /**
     * Every Even host in the 2.4.1 app's constant pool (SP/apk/DELTA_2.3.2_2.4.1.md §6). All except
     * [tailnetHosts] are already covered by [domainSuffixes]; the list exists so the egress test
     * checks each one by name.
     */
    val knownHosts: List<String> = listOf(
        "api2.ev3n.co",
        "api2.evenis.co",
        "api2.evenreal.co",
        "api.evenis.co",
        "api.even-realities.com",
        "api.evenrealities.com",
        "cdn2.evenreal.co",
        "cdn-az.even-realities.com",
        "cdn-az.evenrealities.com",
        "cdn.evenreal.co",
        "cdn-pub.evenhub.evenrealities.com",
        "cdn-pub-dev.evenhub.evenrealities.com",
        "cdn-pub-test.evenhub.evenrealities.com",
        "cdn-pub.hub.evenrealities.com",
        "cdn-pub-dev.hub.evenrealities.com",
        "cdn-pub-test.hub.evenrealities.com",
        "evenapp.evenrealities.com",
        "evenhub.evenrealities.com",
        "pre-g2.evenreal.co",
        "support.evenrealities.com",
        "test.evenhub.evenrealities.com",
        "www.evenrealities.com",
    ) + tailnetHosts

    /** True when [host] (any case, optional trailing dot) is one of Even's names. IP literals never match here. */
    fun matches(host: String): Boolean {
        val h = Hosts.normalise(host)
        return h in tailnetHosts || domainSuffixes.any { h == it || h.endsWith(".$it") }
    }
}
