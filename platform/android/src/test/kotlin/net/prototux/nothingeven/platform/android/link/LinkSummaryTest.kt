package net.prototux.nothingeven.platform.android.link

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkState
import kotlin.test.Test
import kotlin.test.assertEquals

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
        val all = { s: LinkState -> listOf(s, s) }
        assertEquals(WakeNeed.None, wakeNeed(emptyList()))
        assertEquals(WakeNeed.None, wakeNeed(listOf(LinkState.Idle, LinkState.Error)))
        for (s in listOf(LinkState.Negotiating, LinkState.Reviving, LinkState.Ready, LinkState.Probing)) {
            assertEquals(WakeNeed.Held, wakeNeed(all(s)), "$s")
            assertEquals(WakeNeed.Held, wakeNeed(listOf(LinkState.Recovering, s)), "$s")
        }
        for (s in listOf(LinkState.Connecting, LinkState.Recovering)) {
            assertEquals(WakeNeed.Bounded, wakeNeed(all(s)), "$s")
            assertEquals(WakeNeed.Bounded, wakeNeed(listOf(LinkState.Error, s)), "$s")
        }
    }

    @Test
    fun theRingIsAKeptLinkButNotPartOfTheGlassesPhase() {
        val down = KeptLinks(mapOf(Lens.Left to LinkState.Error, Lens.Right to LinkState.Error), ring = LinkState.Ready)
        assertEquals(listOf(LinkState.Error, LinkState.Error, LinkState.Ready), down.states)
        assertEquals(WakeNeed.Held, wakeNeed(down.states), "a ring that is up has engine timers too")
        assertEquals(LinkSummary(LinkPhase.NeedsAttention, "left, right", ring = LinkState.Ready), LinkSummary.of(down))
        assertEquals(LinkSummary(LinkPhase.Starting), LinkSummary.of(KeptLinks()))
    }
}
