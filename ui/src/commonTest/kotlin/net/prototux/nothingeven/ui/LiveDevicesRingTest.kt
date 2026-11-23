package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.HealthMetric
import net.prototux.nothingeven.core.device.HealthRecord
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.RingDriver
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.ScanFilter
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.BatteryDevice
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.live.Backend
import net.prototux.nothingeven.ui.graph.live.GlassesSession
import net.prototux.nothingeven.ui.graph.live.LiveDevices
import net.prototux.nothingeven.ui.graph.live.ObservablePairingStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.test.assertIs
import net.prototux.nothingeven.core.link.BondResult
import kotlin.time.Instant

/** The live backend with a ring driver in the session: status, history, events and registration. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveDevicesRingTest {
    private class FakeDriver(private val paired: Boolean = true) : GlassesDriver {
        override val model = GlassesModel.G2
        override val caps = MutableStateFlow(Capabilities(GlassesModel.G2))
        override val status = MutableStateFlow(GlassesStatus())
        override val events = MutableSharedFlow<GlassesEvent>(extraBufferCapacity = 16)

        override suspend fun run() {
            if (paired) awaitCancellation()
        }

        override fun <P : Port> port(key: PortKey<P>): P? = null
        override suspend fun openSurface(spec: SurfaceSpec): OpenResult = OpenResult.Failed(PortResult.Unsupported)
    }

    private class FakeRing : RingDriver {
        override val status = MutableStateFlow(RingStatus(link = LinkState.Ready, battery = 70))
        override val health = MutableSharedFlow<HealthRecord>(extraBufferCapacity = 16)
        val registeredWith = mutableListOf<GlassesDriver>()
        var running = false

        override suspend fun run() {
            running = true
            try {
                awaitCancellation()
            } finally {
                running = false
            }
        }

        override suspend fun registerWith(glasses: GlassesDriver): PortResult = PortResult.Ok.also { registeredWith += glasses }
    }

    private class FakeBackend(paired: BdAddr? = RING, private val bondAnswer: BondResult = BondResult.NotNeeded) : Backend {
        override val mode = BackendMode.Simulator
        override val pairing = ObservablePairingStore(initial = pairing(ring = paired))
        val bonds = mutableListOf<BdAddr>()
        private val central = object : BleCentral {
            override fun scan(filter: ScanFilter): Flow<Advert> = emptyFlow()
            override fun link(addr: BdAddr): GattLink = error("not used")
            override suspend fun bond(addr: BdAddr, timeout: Duration): BondResult = bondAnswer.also { bonds += addr }
        }

        override fun central(): BleCentral = central
        override fun close() = Unit
    }

    private val driver = FakeDriver()
    private val ring = FakeRing()

    private fun TestScope.devices(backend: FakeBackend = FakeBackend(), session: (Backend) -> GlassesSession) = LiveDevices(
        scope = backgroundScope,
        backends = mapOf(BackendMode.Simulator to backend),
        initial = BackendMode.Simulator,
        newSession = session,
        log = {},
    ).also { runCurrent() }

    @Test
    fun theRingDriversStatusBatteryAndHealthReachTheScreens() = runTest {
        val devices = devices { GlassesSession(driver, ring = ring) }
        assertEquals(RingStatus(link = LinkState.Ready, battery = 70), devices.ring.value)
        assertTrue(ring.running)

        val record = HealthRecord(HealthMetric.HeartRate, Instant.fromEpochSeconds(0), 1.hours, 61.0)
        ring.health.emit(record)
        ring.status.value = RingStatus(link = LinkState.Ready, battery = 69)
        driver.status.value = GlassesStatus(battery = mapOf(Lens.Left to 88))
        runCurrent()

        assertEquals(listOf(record), devices.health.records.value)
        // The two devices' collectors interleave freely; within one device the order is kept.
        val levels = devices.health.battery.value.groupBy({ it.device }, { it.level })
        assertEquals(mapOf(BatteryDevice.Ring to listOf(70, 69), BatteryDevice.LeftLens to listOf(88)), levels)
    }

    @Test
    fun driverEventsAreForwardedAndRegisteringUsesTheRunningGlasses() = runTest {
        val devices = devices { GlassesSession(driver, ring = ring) }
        val seen = mutableListOf<GlassesEvent>()
        backgroundScope.launch { devices.events.collect { seen += it } }
        runCurrent()
        driver.events.emit(ForwardedInput.Click)
        runCurrent()
        assertEquals(listOf<GlassesEvent>(ForwardedInput.Click), seen)

        assertEquals(Outcome.Ok(), devices.registerRing())
        assertEquals(listOf<GlassesDriver>(driver), ring.registeredWith)
    }

    @Test
    fun withoutARingDriverAPairedRingIsIdleAndCannotRegister() = runTest {
        val devices = devices { GlassesSession(driver) }
        assertEquals(RingStatus(), devices.ring.value)
        assertTrue(devices.registerRing() is Outcome.Unsupported)

        devices.forgetRing()
        runCurrent()
        assertEquals(null, devices.ring.value)
        assertEquals(Outcome.Failed("No ring paired"), devices.registerRing())
    }

    @Test
    fun aRingIsSavedOnlyOnceAndroidBondedIt() = runTest {
        // D49: the bond comes first; a declined pairing prompt leaves no ring paired and says what to do.
        val declined = FakeBackend(paired = null, bondAnswer = BondResult.Failed("Android did not pair it"))
        val devices = devices(declined) { GlassesSession(driver, ring = ring) }
        val failed = assertIs<Outcome.Failed>(devices.pairRing(RING))
        assertTrue("accept Android's pairing request" in failed.detail, failed.detail)
        assertEquals(null, devices.pairing.value?.ring)
        assertEquals(listOf(RING), declined.bonds)

        val bonded = FakeBackend(paired = null, bondAnswer = BondResult.Bonded)
        val ok = devices(bonded) { GlassesSession(driver, ring = ring) }
        assertEquals(Outcome.Ok(), ok.pairRing(RING))
        assertEquals(RING, ok.pairing.value?.ring)
    }

    @Test
    fun theRingKeepsRunningWhenTheGlassesDriverReturns() = runTest {
        val devices = devices { GlassesSession(FakeDriver(paired = false), ring = ring) }
        assertTrue(ring.running, "battery and health need no glasses")
        assertEquals(70, devices.ring.value?.battery)

        devices.stop()
        assertFalse(ring.running)
    }
}
