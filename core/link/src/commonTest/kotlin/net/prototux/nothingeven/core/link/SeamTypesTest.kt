package net.prototux.nothingeven.core.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource
import kotlin.uuid.Uuid

class SeamTypesTest {
    private val svc = Uuid.parse("00002760-08c2-11e1-9073-0e8ac72e0000")
    private val write = CharId(svc, Uuid.parse("00002760-08c2-11e1-9073-0e8ac72e5401"))

    @Test
    fun bdAddrNormalisesAndRejects() {
        assertEquals("02:00:00:A1:FA:4D", BdAddr.parse(" 02:00:00:a1:fa:4d ")?.value)
        assertNull(BdAddr.parse("02:00:00:a1:fa"))
        assertNull(BdAddr.parse("02-00-00-a1-fa-4d"))
        assertFailsWith<IllegalArgumentException> { BdAddr.of("nope") }
    }

    @Test
    fun scanFilterNeedsEveryNonEmptyCriterion() {
        val a = Advert(BdAddr.of("02:00:00:B2:CD:50"), "Even G2_32_R_ABC", -60, setOf(svc))
        assertTrue(ScanFilter().matches(a))
        assertTrue(ScanFilter(namePrefixes = setOf("Even G2")).matches(a))
        assertTrue(ScanFilter(namePrefixes = setOf("Even G2"), services = setOf(svc)).matches(a))
        assertFalse(ScanFilter(namePrefixes = setOf("Even G2"), addresses = setOf(BdAddr.of("00:00:00:00:00:01"))).matches(a))
        assertFalse(ScanFilter(namePrefixes = setOf("R1")).matches(a.copy(name = null)))
    }

    @Test
    fun theRingFilterMatchesR1AnywhereInTheNameAndNeverAG2Lens() {
        val ring = Advert(BdAddr.of("02:00:00:B2:CD:51"), "Even R1_6A2F", -70)
        assertTrue(R1Scan.FILTER.matches(ring))
        assertTrue(R1Scan.FILTER.matches(ring.copy(name = "R1 ring")), "v1 matched a substring, not a prefix")
        assertTrue(R1Scan.FILTER.matches(ring.copy(services = setOf(svc))), "services are not required")
        assertFalse(R1Scan.FILTER.matches(ring.copy(name = null)), "a nameless sighting does not match yet")
        assertFalse(R1Scan.FILTER.matches(ring.copy(name = "Even G2_32_R_D4DE80")))
        assertFalse(R1Scan.FILTER.copy(namePrefixes = setOf("Even G2")).matches(ring), "criteria still combine with AND")
    }

    @Test
    fun byteCarryingTypesCompareByContent() {
        assertEquals(GattEvent.Notify(write, byteArrayOf(1, 2)), GattEvent.Notify(write, byteArrayOf(1, 2)))
        val w = { b: Byte -> LinkOutput.WriteFrame(LinkId("R"), FrameToken(1), 0, write, byteArrayOf(b), WriteMode.WithoutResponse) }
        assertEquals(w(7), w(7))
        assertFalse(w(7) == w(8))
    }

    @Test
    fun monotonicClockFollowsItsSourceOnly() {
        val src = TestTimeSource()
        val origin = Instant.fromEpochSeconds(1_000)
        val clock = MonotonicClock(origin, src)
        assertEquals(origin, clock.now())
        src += 3.seconds
        assertEquals(origin + 3.seconds, clock.now())
    }

    @Test
    fun policyAndPlansRejectNonsense() {
        assertFailsWith<IllegalArgumentException> { LinkPolicy(ConnectOpts(), requestMtu = 247, minMtu = 300) }
        assertFailsWith<IllegalArgumentException> { ConnectOpts(attempts = 0) }
        assertFailsWith<IllegalArgumentException> { ProbePlan(emptyMap(), badThreshold = 0) }
        assertFailsWith<IllegalArgumentException> { OutFrame(FrameToken(1), LinkId("R"), write, emptyList()) }
    }

    @Test
    fun heartbeatPlanFiltersByMode() {
        val sync = HeartbeatBeat(HeartbeatKind("sync"), LinkId("L"), 15.seconds)
        val hub = HeartbeatBeat(HeartbeatKind("hub"), LinkId("R"), 5.seconds, mode = LinkMode.Hub)
        val plan = HeartbeatPlan(listOf(sync, hub))
        assertEquals(listOf(sync), plan.beatsFor(LinkMode.Native))
        assertEquals(listOf(sync, hub), plan.beatsFor(LinkMode.Hub))
    }
}
