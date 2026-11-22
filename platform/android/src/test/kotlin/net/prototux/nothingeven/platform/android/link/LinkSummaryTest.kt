package net.prototux.nothingeven.platform.android.link

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkSummaryTest {
    private fun of(left: LinkState, right: LinkState) = LinkSummary.of(mapOf(Lens.Left to left, Lens.Right to right))

    @Test
    fun phases() {
        assertEquals(LinkSummary(LinkPhase.Starting), LinkSummary.of(emptyMap()))
        assertEquals(LinkSummary(LinkPhase.Starting), of(LinkState.Idle, LinkState.Idle))
        assertEquals(LinkSummary(LinkPhase.Connecting), of(LinkState.Connecting, LinkState.Reviving))
        assertEquals(LinkSummary(LinkPhase.Connected), of(LinkState.Ready, LinkState.Probing))
        assertEquals(LinkSummary(LinkPhase.PartlyConnected, "right"), of(LinkState.Recovering, LinkState.Ready))
        assertEquals(LinkSummary(LinkPhase.Recovering), of(LinkState.Recovering, LinkState.Connecting))
        assertEquals(LinkSummary(LinkPhase.NeedsAttention, "left"), of(LinkState.Error, LinkState.Ready))
    }

    @Test
    fun wakeLockStates() {
        assertFalse(needsWakeLock(emptyMap()))
        assertFalse(needsWakeLock(mapOf(Lens.Left to LinkState.Idle, Lens.Right to LinkState.Error)))
        LinkState.entries.filter { it != LinkState.Idle && it != LinkState.Error }.forEach {
            assertTrue(needsWakeLock(mapOf(Lens.Left to LinkState.Error, Lens.Right to it)), "$it")
        }
    }
}
