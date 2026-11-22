package net.prototux.nothingeven.core.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetPolicyTest {
    private val weather = FeatureId("weather")
    private val firmware = FeatureId("firmware")
    private var settings = NetSettings()
    private val ptr = mutableMapOf<String, String>()
    private val lookedUp = mutableListOf<String>()
    private val policy = NetPolicy({ settings }) { ip -> lookedUp += ip; ptr[ip] }

    @Test
    fun everyEvenNameIsBlockedByDefault() {
        val names = EvenCloud.knownHosts + EvenCloud.domainSuffixes + EvenCloud.domainSuffixes.map { "future.svc.$it" }
        for (host in names) assertEquals(Verdict.BlockedEvenCloud, policy.decide(host, weather), host)
    }

    @Test
    fun matchingIgnoresCaseAndTheRootDotButNotLookalikes() {
        assertEquals(Verdict.BlockedEvenCloud, policy.decide("API.EvenRealities.COM.", weather))
        assertEquals(Verdict.Allow, policy.decide("notevenrealities.com", weather))
        assertEquals(Verdict.Allow, policy.decide("evenrealities.com.example.org", weather))
        assertEquals(Verdict.Allow, policy.decide("evenreal.com", weather))
    }

    @Test
    fun tailscaleAndMapboxStayOpen() {
        assertEquals(Verdict.Allow, policy.decide("assistant.tail1234.ts.net", weather))
        assertEquals(Verdict.Allow, policy.decide("other.tailea7187.ts.net", weather))
        assertEquals(Verdict.Allow, policy.decide("api.mapbox.com", weather))
        assertEquals(Verdict.BlockedEvenCloud, policy.decide("evenworkspace-cloud.tailea7187.ts.net", weather))
    }

    @Test
    fun theMasterSwitchAloneOpensNothing() {
        settings = NetSettings(evenCloud = true)
        assertEquals(Verdict.BlockedEvenCloud, policy.decide("api2.evenreal.co", firmware))
        settings = NetSettings(evenCloud = true, evenCloudFeatures = setOf(firmware))
        assertEquals(Verdict.Allow, policy.decide("api2.evenreal.co", firmware))
        assertEquals(Verdict.BlockedEvenCloud, policy.decide("api2.evenreal.co", weather))
        settings = NetSettings(evenCloud = false, evenCloudFeatures = setOf(firmware))
        assertEquals(Verdict.BlockedEvenCloud, policy.decide("api2.evenreal.co", firmware))
    }

    @Test
    fun ipLiteralsThatReverseToEvenAreBlocked() {
        ptr["203.0.113.7"] = "edge-3.cdn.evenreal.co."
        ptr["2001:db8::7"] = "api.evenrealities.com"
        assertEquals(Verdict.BlockedEvenCloud, policy.decide("203.0.113.7", weather))
        assertEquals(Verdict.BlockedEvenCloud, policy.decide("[2001:DB8::7]", weather))
        assertEquals(Verdict.Allow, policy.decide("192.168.1.20", weather))
    }

    @Test
    fun reverseLookupsOnlyWhenTheyCanChangeTheVerdict() {
        policy.decide("weather.example.org", weather)
        policy.decide("127.0.0.1", weather)
        settings = NetSettings(evenCloud = true, evenCloudFeatures = setOf(weather))
        policy.decide("203.0.113.7", weather)
        settings = NetSettings(offline = true)
        policy.decide("203.0.113.8", weather)
        assertEquals(emptyList(), lookedUp)
    }

    @Test
    fun aFailingReverseLookupAllows() {
        val throwing = NetPolicy({ NetSettings() }) { error("resolver down") }
        assertEquals(Verdict.Allow, throwing.decide("192.0.2.1", weather))
    }

    @Test
    fun offlineBlocksEverythingButLoopback() {
        settings = NetSettings(offline = true)
        assertEquals(Verdict.BlockedOffline, policy.decide("weather.example.org", weather))
        assertEquals(Verdict.BlockedOffline, policy.decide("192.168.1.20", weather))
        assertEquals(Verdict.BlockedEvenCloud, policy.decide("api.evenis.co", weather))
        for (host in listOf("localhost", "127.0.0.1", "127.8.9.10", "::1", "[::1]")) {
            assertEquals(Verdict.Allow, policy.decide(host, weather), host)
        }
    }

    @Test
    fun cleartextOnlyToListedHosts() {
        settings = NetSettings(cleartextHosts = setOf("Assistant.local", "192.168.1.20"))
        assertEquals(Verdict.Allow, policy.decide("assistant.local", weather, secure = false))
        assertEquals(Verdict.Allow, policy.decide("192.168.1.20", weather, secure = false))
        assertEquals(Verdict.BlockedCleartext, policy.decide("weather.example.org", weather, secure = false))
        assertEquals(Verdict.BlockedCleartext, policy.decide("localhost", weather, secure = false))
        assertEquals(Verdict.Allow, policy.decide("weather.example.org", weather, secure = true))
        assertTrue(policy.allowsCleartext("ASSISTANT.LOCAL."))
        assertFalse(policy.allowsCleartext("other.local"))
    }

    @Test
    fun listingAnEvenHostForCleartextDoesNotOpenIt() {
        settings = NetSettings(cleartextHosts = setOf("api.evenrealities.com"))
        assertEquals(Verdict.BlockedEvenCloud, policy.decide("api.evenrealities.com", weather, secure = false))
    }

    @Test
    fun aScopedGrantOpensOnlyItsHostsForItsFeatureAndNeverOffline() {
        settings = NetSettings(scopedGrant = ScopedGrant(firmware, setOf("API2.evenreal.co.")))
        assertEquals(Verdict.Allow, policy.decide("api2.evenreal.co", firmware))
        assertEquals(Verdict.BlockedEvenCloud, policy.decide("api2.evenreal.co", weather), "another feature")
        assertEquals(Verdict.BlockedEvenCloud, policy.decide("api.evenrealities.com", firmware), "a host it does not name")
        assertEquals(Verdict.BlockedCleartext, policy.decide("api2.evenreal.co", firmware, secure = false))
        settings = settings.copy(offline = true)
        assertEquals(Verdict.BlockedOffline, policy.decide("api2.evenreal.co", firmware))
    }
}
