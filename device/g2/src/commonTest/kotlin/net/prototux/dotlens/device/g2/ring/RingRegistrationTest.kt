package net.prototux.nothingeven.device.g2.ring

import g2.dev_config_protocol.DevCfgDataPackage
import g2.dev_config_protocol.eDevCfgCommandId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.HealthRecord
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.ScanFilter
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply

class RingRegistrationTest {
    private val paired = BdAddr.of("C2:00:00:C3:F0:B8")
    private val other = BdAddr.of("02:00:00:00:03:01")

    private fun ringInfo(s: FakeTransport.Sent) = DevCfgDataPackage.ADAPTER.decode(s.payload).also {
        assertEquals(eDevCfgCommandId.RING_CONNECT_INFO, it.commandId)
    }.ringInfo!!

    @Test
    fun registerSendsRingConnectInfoWithTheMacLittleEndianOnTheRightLens() = runTest {
        val t = FakeTransport()
        val port = G2RingPort(t, 1.seconds) { null }
        assertEquals(PortResult.Ok, port.register(paired))

        val s = t.sent.single()
        assertEquals(ServiceTable.DEV_CONFIG, s.request.sid)
        assertEquals(Lens.Right, s.request.lens)
        assertEquals(FramePurpose.Content, s.request.purpose)
        val info = ringInfo(s)
        assertTrue(info.connectRing)
        val littleEndian = byteArrayOf(0xB8.toByte(), 0xF0.toByte(), 0xC3.toByte(), 0x00, 0x00, 0xC2.toByte())
        assertContentEquals(littleEndian, info.ringMac.toByteArray())
    }

    @Test
    fun reviveSendsThePairedRingUntilAnotherIsRegistered() = runTest {
        val t = FakeTransport()
        val port = G2RingPort(t, 1.seconds) { paired }
        assertIs<StepOutcome.Skipped>(port.reviveRegistration(Lens.Left))
        assertEquals(StepOutcome.Passed, port.reviveRegistration(Lens.Right))
        port.register(other)
        assertEquals(StepOutcome.Passed, port.reviveRegistration(Lens.Right))

        assertEquals(listOf(FramePurpose.Init, FramePurpose.Content, FramePurpose.Init), t.sent.map { it.request.purpose })
        assertContentEquals(paired.wireBytes(), ringInfo(t.sent[0]).ringMac.toByteArray())
        assertContentEquals(other.wireBytes(), ringInfo(t.sent[2]).ringMac.toByteArray())
    }

    @Test
    fun aRegistrationWhileDisconnectedIsKeptForTheNextReconnect() = runTest {
        val t = FakeTransport { G2Reply.Failed(PortResult.NotConnected) }
        val port = G2RingPort(t, 1.seconds) { null }
        assertEquals(PortResult.NotConnected, port.register(other))
        assertEquals(other, port.ring)

        assertIs<StepOutcome.Failed>(port.reviveRegistration(Lens.Right))
        t.respond = { G2Reply.TimedOut }
        assertIs<StepOutcome.Skipped>(port.reviveRegistration(Lens.Right), "no reply is best effort")
        t.respond = { FakeTransport.ack(it) }
        assertEquals(StepOutcome.Passed, port.reviveRegistration(Lens.Right))
    }

    @Test
    fun reviveWithoutAnyRingIsSkipped() = runTest {
        val t = FakeTransport()
        assertIs<StepOutcome.Skipped>(G2RingPort(t, 1.seconds) { null }.reviveRegistration(Lens.Right))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun registerWithHandsThePairedRingToTheGlassesPort() = runTest {
        val port = G2RingPort(FakeTransport(), 1.seconds) { null }
        val driver = R1Driver(NO_CENTRAL, pairing(paired), NO_STORE)
        assertEquals(PortResult.Ok, driver.registerWith(FakeGlasses(mapOf(RingRegistrationPort to port))))
        assertEquals(paired, port.ring)

        assertEquals(PortResult.Unsupported, driver.registerWith(FakeGlasses(emptyMap())))
        val unpaired = R1Driver(NO_CENTRAL, pairing(null), NO_STORE)
        assertIs<PortResult.Rejected>(unpaired.registerWith(FakeGlasses(mapOf(RingRegistrationPort to port))))
    }

    private fun BdAddr.wireBytes() = toString().split(':').map { it.toInt(16).toByte() }.reversed().toByteArray()

    private fun pairing(ring: BdAddr?) = object : PairingStore {
        override suspend fun load() = Pairing(GlassesModel.G2, emptyMap(), ring, Instant.fromEpochSeconds(0))
        override suspend fun save(pairing: Pairing) {}
        override suspend fun clear() {}
    }

    private class FakeGlasses(private val ports: Map<PortKey<*>, Port>) : GlassesDriver {
        override val model = GlassesModel.G2
        override val caps: StateFlow<Capabilities> = MutableStateFlow(Capabilities(GlassesModel.G2, ports = ports.keys))
        override val status: StateFlow<GlassesStatus> = MutableStateFlow(GlassesStatus())
        override val events = emptyFlow<GlassesEvent>()
        override suspend fun run() {}

        @Suppress("UNCHECKED_CAST")
        override fun <P : Port> port(key: PortKey<P>): P? = ports[key] as P?

        override suspend fun openSurface(spec: SurfaceSpec): OpenResult = OpenResult.Failed(PortResult.Unsupported)
    }

    private companion object {
        val NO_CENTRAL = object : BleCentral {
            override fun scan(filter: ScanFilter) = error("the registration never scans")
            override fun link(addr: BdAddr) = error("the registration never connects")
        }
        val NO_STORE = object : RingHealthStore {
            override suspend fun saveRecords(records: List<HealthRecord>) {}
            override suspend fun saveSleep(record: SleepRecord) {}
        }
    }
}
