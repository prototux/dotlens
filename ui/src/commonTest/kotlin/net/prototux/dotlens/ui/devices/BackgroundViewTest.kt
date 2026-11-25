package net.prototux.nothingeven.ui.devices

import net.prototux.nothingeven.ui.graph.BackgroundState
import net.prototux.nothingeven.ui.graph.CompanionPhase
import net.prototux.nothingeven.ui.graph.CompanionStatus
import net.prototux.nothingeven.ui.onboarding.FirstRunModel
import net.prototux.nothingeven.ui.onboarding.FirstRunStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** D50: the "Allow background connection" step's states and its battery fallback. */
class BackgroundViewTest {
    private fun state(glasses: CompanionPhase, ring: CompanionPhase = CompanionPhase.NotPaired, supported: Boolean = true, battery: Boolean = false) =
        BackgroundState(true, supported, CompanionStatus(glasses), CompanionStatus(ring), battery)

    @Test
    fun nothingDefiniteBeforeTheSystemWasRead() {
        assertFalse(BackgroundView.of(BackgroundState()).loaded)
    }

    @Test
    fun eachPhaseOffersItsAction() {
        assertEquals(RowAction.Allow, BackgroundView.of(state(CompanionPhase.NotAssociated)).rows.single().action)
        assertEquals(null, BackgroundView.of(state(CompanionPhase.Asking)).rows.single().action)
        for (p in listOf(CompanionPhase.Declined, CompanionPhase.NotFound, CompanionPhase.Failed)) {
            assertEquals(RowAction.Retry, BackgroundView.of(state(p)).rows.single().action, "$p")
        }
        val done = BackgroundView.of(state(CompanionPhase.Associated, battery = true))
        assertTrue(done.allowed)
        assertEquals(null, done.rows.single().action)
        assertEquals(Fallback.Hidden, done.fallback)
    }

    @Test
    fun theRingRowShowsOnlyOnceARingIsPaired() {
        assertEquals(1, BackgroundView.of(state(CompanionPhase.Associated)).rows.size)
        val rows = BackgroundView.of(state(CompanionPhase.Associated, ring = CompanionPhase.NotAssociated)).rows
        assertEquals(listOf(null, RowAction.Allow), rows.map { it.action })
    }

    @Test
    fun theBatteryFallbackIsOfferedWhenTheAssociationIsDeclinedOrUnavailable() {
        assertEquals(Fallback.Hidden, BackgroundView.of(state(CompanionPhase.NotAssociated)).fallback, "ask first")
        assertEquals(Fallback.Offer, BackgroundView.of(state(CompanionPhase.Declined)).fallback)
        assertEquals(Fallback.Offer, BackgroundView.of(state(CompanionPhase.NotFound)).fallback)
        val unsupported = BackgroundView.of(state(CompanionPhase.NotAssociated, supported = false))
        assertEquals(Fallback.Offer, unsupported.fallback)
        assertTrue(unsupported.rows.isEmpty())
        assertNotNull(unsupported.note)
        assertFalse(unsupported.allowed)

        val viaBattery = BackgroundView.of(state(CompanionPhase.Declined, battery = true))
        assertEquals(Fallback.Done, viaBattery.fallback)
        assertTrue(viaBattery.allowed)
        assertEquals(Fallback.Offer, BackgroundView.of(state(CompanionPhase.Associated, battery = false)).fallback, "optimised again in Settings")
    }

    @Test
    fun theFirstRunStepIsThereOnlyWhereThePlatformAsks() {
        assertFalse(FirstRunStep.Background in FirstRunModel.stepsFor(emptyList()))
        val steps = FirstRunModel.stepsFor(emptyList(), background = true)
        assertEquals(steps.indexOf(FirstRunStep.Ring) + 1, steps.indexOf(FirstRunStep.Background), "after both pairings")
    }
}
