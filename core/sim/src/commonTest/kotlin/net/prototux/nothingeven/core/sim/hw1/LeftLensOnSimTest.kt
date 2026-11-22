package net.prototux.nothingeven.core.sim.hw1

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.sim.hw1.Hw1Rig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Hardware test 1: the left lens was torn down every ~25 s (66 recoveries in 28 min) because its time sync is
 * answered on the right link. The sim now answers the same way (I110, I111).
 */
class LeftLensOnSimTest {
    @Test
    fun theLeftLensStaysUpForMinutesAndNothingCountsAsUnmatched() = runTest {
        val r = connected()
        delay(4.minutes)
        assertEquals(LinkState.Ready, r.driver.status.value.links[Lens.Left])
        assertTrue(r.metrics.none { it is LinkMetric.Recovery }, "recoveries: ${r.metrics.filterIsInstance<LinkMetric.Recovery>()}")
        assertTrue(r.metrics.none { it is LinkMetric.BadTick && it.link.name == "L" }, "the left lens has no ack watchdog")
        assertTrue(r.logs.none { "[Left] step time_sync skipped" in it }, "the left time sync passes on its write")
        assertTrue(r.logs.none { "no probe frame" in it })
        // Heartbeat replies on both links and the right link's echoes of left requests are expected, not unmatched.
        assertEquals(emptyList(), r.unmatched().filter { it.key shr 8 == DEV_CONFIG })
    }

    private companion object {
        const val DEV_CONFIG = 0x80
    }
}
