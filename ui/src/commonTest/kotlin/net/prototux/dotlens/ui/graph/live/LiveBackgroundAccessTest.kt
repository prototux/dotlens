package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.ui.graph.CompanionDevice
import net.prototux.nothingeven.ui.graph.CompanionPhase
import net.prototux.nothingeven.ui.graph.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/** D50: one association per device, observed for presence, removed when the device is forgotten. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveBackgroundAccessTest {
    private val left = BdAddr.of("02:00:00:D5:00:01")
    private val right = BdAddr.of("02:00:00:D4:DE:80")
    private val ring = BdAddr.of("C4:11:22:33:44:55")
    private fun paired(withRing: Boolean = true) =
        Pairing(GlassesModel.G2, mapOf(Lens.Left to left, Lens.Right to right), ring.takeIf { withRing }, Instant.fromEpochSeconds(0))

    private class FakeCompanion(override val supported: Boolean = true) : CompanionDevices {
        val held = mutableSetOf<BdAddr>()
        val asked = mutableListOf<CompanionTarget>()
        val observed = mutableListOf<BdAddr>()
        val removed = mutableListOf<BdAddr>()
        var answer: AssociateResult = AssociateResult.Associated
        var gate: CompletableDeferred<Unit>? = null
        var unrestricted = false
        var batteryPrompts = 0

        override suspend fun associated(): Set<BdAddr> = held.toSet()

        override suspend fun associate(target: CompanionTarget): AssociateResult {
            asked += target
            gate?.await()
            if (answer == AssociateResult.Associated) {
                held += target.addr
                unrestricted = true // the association exempts the app (REQUEST_COMPANION_RUN_IN_BACKGROUND)
            }
            return answer
        }

        override suspend fun disassociate(addr: BdAddr): Boolean {
            removed += addr
            return held.remove(addr)
        }

        override suspend fun observe(addr: BdAddr): Boolean {
            observed += addr
            return addr in held
        }

        override fun batteryUnrestricted(): Boolean = unrestricted

        override suspend fun requestUnrestrictedBattery(): Outcome {
            batteryPrompts++
            unrestricted = true
            return Outcome.Ok()
        }
    }

    @Test
    fun theGlassesAreAssociatedByTheirRightLensAndObserved() = runTest {
        val companion = FakeCompanion()
        companion.gate = CompletableDeferred()
        val access = LiveBackgroundAccess(MutableStateFlow(paired()), companion, backgroundScope)
        runCurrent()
        assertEquals(CompanionPhase.NotAssociated, access.state.value.glasses.phase)

        val done = backgroundScope.launch { access.associate(CompanionDevice.Glasses) }
        runCurrent()
        assertEquals(CompanionPhase.Asking, access.state.value.glasses.phase)
        assertEquals(listOf(CompanionTarget(CompanionDevice.Glasses, right)), companion.asked, "one dialog, the right lens")
        companion.gate!!.complete(Unit)
        done.join()
        runCurrent()

        assertEquals(CompanionPhase.Associated, access.state.value.glasses.phase)
        assertEquals(listOf(right), companion.observed)
        assertTrue(access.state.value.batteryUnrestricted)
        assertEquals(CompanionPhase.NotAssociated, access.state.value.ring.phase, "the ring is its own association (D50), apart from its D49 bond")
    }

    @Test
    fun aDeclinedDialogIsShownAndCanBeAskedAgain() = runTest {
        val companion = FakeCompanion().apply { answer = AssociateResult.Declined }
        val access = LiveBackgroundAccess(MutableStateFlow(paired()), companion, backgroundScope)
        runCurrent()
        assertIs<Outcome.Failed>(access.associate(CompanionDevice.Glasses))
        runCurrent()
        assertEquals(CompanionPhase.Declined, access.state.value.glasses.phase)

        companion.answer = AssociateResult.NotFound
        access.associate(CompanionDevice.Glasses)
        runCurrent()
        assertEquals(CompanionPhase.NotFound, access.state.value.glasses.phase)
        assertEquals(LiveBackgroundAccess.NOT_FOUND, access.state.value.glasses.detail)

        companion.answer = AssociateResult.Associated
        assertIs<Outcome.Ok>(access.associate(CompanionDevice.Glasses))
        runCurrent()
        assertEquals(CompanionPhase.Associated, access.state.value.glasses.phase)
    }

    @Test
    fun withoutCompanionSupportTheBatteryFallbackStillWorks() = runTest {
        val companion = FakeCompanion(supported = false)
        val access = LiveBackgroundAccess(MutableStateFlow(paired()), companion, backgroundScope)
        runCurrent()
        assertIs<Outcome.Unsupported>(access.associate(CompanionDevice.Glasses))
        assertEquals(emptyList(), companion.asked)

        assertIs<Outcome.Ok>(access.requestUnrestrictedBattery())
        runCurrent()
        assertEquals(1, companion.batteryPrompts)
        assertTrue(access.state.value.batteryUnrestricted)
        assertIs<Outcome.Ok>(access.requestUnrestrictedBattery())
        assertEquals(1, companion.batteryPrompts, "not asked again once allowed")
    }

    @Test
    fun forgettingADeviceDisassociatesItButAPairingReadAtStartRemovesNothing() = runTest {
        val companion = FakeCompanion().apply { held += right; held += ring }
        val pairing = MutableStateFlow<Pairing?>(null)
        val access = LiveBackgroundAccess(pairing, companion, backgroundScope)
        runCurrent()
        pairing.value = paired() // restored from the file after start
        runCurrent()
        assertEquals(emptyList(), companion.removed)

        pairing.value = paired().copy(ring = null) // Forget ring
        runCurrent()
        assertEquals(listOf(ring), companion.removed)
        pairing.value = paired(withRing = false).copy(lenses = emptyMap()) // Forget glasses
        runCurrent()
        assertEquals(listOf(ring, right), companion.removed)
        assertEquals(CompanionPhase.NotPaired, access.state.value.glasses.phase)
    }

    @Test
    fun refreshReadsTheSystemAndReassertsPresenceObservation() = runTest {
        val companion = FakeCompanion()
        val access = LiveBackgroundAccess(MutableStateFlow(paired()), companion, backgroundScope)
        runCurrent()
        assertTrue(access.state.value.loaded)
        companion.held += right // allowed meanwhile, e.g. before an update
        access.refresh()
        runCurrent()
        assertEquals(CompanionPhase.Associated, access.state.value.glasses.phase)
        assertEquals(listOf(right), companion.observed, "observed again, for the reboot case")
    }
}
