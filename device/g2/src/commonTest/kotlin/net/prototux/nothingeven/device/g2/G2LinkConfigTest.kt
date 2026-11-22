package net.prototux.nothingeven.device.g2

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.link.G2Heartbeats
import net.prototux.nothingeven.device.g2.link.G2LinkConfig
import net.prototux.nothingeven.device.g2.link.G2Links
import net.prototux.nothingeven.device.g2.link.G2Probes
import net.prototux.nothingeven.device.g2.link.G2Steps

/** The G2 values handed to the link engine (PLAN §2.2 fixes 1, 12, 15, 17; `G2_BLE_PROTOCOL.md` §9). */
class G2LinkConfigTest {
    @Test
    fun hubKeepaliveRunsEvery5sOnTheRightLensInBothModes() {
        // PROTOCOL_NATIVE.md §2.2: the native dashboard needs the EvenHub keepalive too (decision I31).
        val kinds = mapOf(LinkMode.Hub to G2Heartbeats.HUB_KEEPALIVE, LinkMode.Native to G2Heartbeats.HUB_SESSION)
        for ((mode, kind) in kinds) {
            val beat = G2LinkConfig.heartbeat.beatsFor(mode).filter { it.kind in kinds.values }.single()
            assertEquals(kind, beat.kind, "$mode")
            assertEquals(5.seconds, beat.period)
            assertEquals(G2Links.RIGHT, beat.link)
        }
    }

    @Test
    fun syncKeepaliveEvery15sPerLensLeftThenRightTwoSecondsLater() {
        for (mode in LinkMode.entries) {
            val sync = G2LinkConfig.heartbeat.beatsFor(mode).filter { it.kind == G2Heartbeats.SYNC }.associateBy { it.link }
            assertEquals(setOf(G2Links.LEFT, G2Links.RIGHT), sync.keys, "$mode")
            assertTrue(sync.values.all { it.period == 15.seconds })
            assertEquals(Duration.ZERO, sync.getValue(G2Links.LEFT).offset)
            assertEquals(2.seconds, sync.getValue(G2Links.RIGHT).offset)
        }
    }

    @Test
    fun probeDependsOnTheMode() {
        assertEquals(G2Probes.HUB_TEXT, G2LinkConfig.probe.kinds[LinkMode.Hub])
        assertEquals(G2Probes.TIME_SYNC, G2LinkConfig.probe.kinds[LinkMode.Native])
        assertEquals(6, G2LinkConfig.probe.badThreshold)
    }

    @Test
    fun mtuFitsTheLargestPacket() {
        val p = G2LinkConfig.policy
        assertEquals(247, p.requestMtu)
        assertEquals(AaFrame.MAX_PACKET_LEN + 3, p.minMtu)
        assertTrue(p.minMtu <= p.requestMtu)
    }

    @Test
    fun hubReviveAddsTheRelayoutThenTheMicrophone() {
        val native = G2LinkConfig.policy.reviveSteps.getValue(LinkMode.Native)
        val hub = G2LinkConfig.policy.reviveSteps.getValue(LinkMode.Hub)
        // The mic dies with the page, so it is re-armed after the relayout.
        assertEquals(native + G2Steps.HUB_RELAYOUT + G2Steps.MIC, hub)
        assertEquals(G2Steps.AUTH, native.first())
        assertEquals(G2Steps.INIT, G2LinkConfig.policy.initSteps)
    }
}
