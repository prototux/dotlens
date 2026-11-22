package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.devices.DevicesModel
import net.prototux.nothingeven.ui.devices.RingDiagnosis
import net.prototux.nothingeven.ui.devices.ScanResults
import net.prototux.nothingeven.ui.devices.ScanUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class RingDiagnosisTest {
    private val connecting = RingStatus(link = LinkState.Connecting)
    private val ringAdvert = Advert(RING, "Even R1_SIM001", -60)
    private val oddlyNamed = Advert(RING, null, -60)

    @Test
    fun rules() {
        assertEquals(RingDiagnosis.NotPaired, RingDiagnosis.of(null, null, null))
        assertEquals(RingDiagnosis.Connected, RingDiagnosis.of(RING, RingStatus(link = LinkState.Ready), false))
        assertEquals(RingDiagnosis.Failed, RingDiagnosis.of(RING, RingStatus(link = LinkState.Error), true))
        assertEquals(RingDiagnosis.Connecting, RingDiagnosis.of(RING, connecting, null))
        assertEquals(RingDiagnosis.HeldElsewhere, RingDiagnosis.of(RING, connecting, false))
        assertEquals(RingDiagnosis.Advertising, RingDiagnosis.of(RING, RingStatus(), true))
    }

    @Test
    fun onlyAFinishedScanProvesAbsence() {
        assertEquals(null, RingDiagnosis.seenIn(ScanUi(running = true), RING))
        assertEquals(false, RingDiagnosis.seenIn(ScanUi(finished = true), RING))
        assertEquals(true, RingDiagnosis.seenIn(ScanUi(running = true, results = ScanResults(other = listOf(oddlyNamed))), RING))
        assertEquals(null, RingDiagnosis.seenIn(ScanUi(finished = true), null))
    }

    @Test
    fun aFullScanWithoutTheRingSaysAnotherAppHoldsIt() = runTest {
        val graph = FakeGraph()
        graph.devices.pairing.value = pairing(ring = RING)
        graph.devices.ring.value = connecting
        graph.devices.adverts = flow { awaitCancellation() }
        val model = DevicesModel(graph, backgroundScope, scanDuration = 5.seconds)
        runCurrent()
        assertEquals(RingDiagnosis.Connecting, model.state.value.ringDiagnosis)

        model.startScan()
        advanceTimeBy(2.seconds)
        assertEquals(RingDiagnosis.Connecting, model.state.value.ringDiagnosis, "a running scan proves nothing yet")
        advanceTimeBy(4.seconds)
        assertEquals(RingDiagnosis.HeldElsewhere, model.state.value.ringDiagnosis)

        graph.devices.ring.value = RingStatus(link = LinkState.Ready)
        runCurrent()
        assertEquals(RingDiagnosis.Connected, model.state.value.ringDiagnosis)
    }

    @Test
    fun aStoppedScanProvesNothing() = runTest {
        val graph = FakeGraph()
        graph.devices.pairing.value = pairing(ring = RING)
        graph.devices.adverts = flow { awaitCancellation() }
        val model = DevicesModel(graph, backgroundScope)
        model.startScan()
        runCurrent()
        model.stopScan()
        runCurrent()
        assertEquals(RingDiagnosis.Connecting, model.state.value.ringDiagnosis)
    }

    @Test
    fun aRingFoundByTheScanIsAdvertisingAndRegisterCallsTheBackend() = runTest {
        val graph = FakeGraph()
        graph.devices.pairing.value = pairing(ring = RING)
        graph.devices.ring.value = RingStatus()
        graph.devices.adverts = flowOf(ringAdvert)
        val model = DevicesModel(graph, backgroundScope)
        model.startScan()
        runCurrent()
        assertEquals(RingDiagnosis.Advertising, model.state.value.ringDiagnosis)

        model.registerRing()
        runCurrent()
        assertEquals(listOf("scan", "registerRing"), graph.devices.calls)
    }
}
