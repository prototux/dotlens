package net.prototux.nothingeven.core.sim.firmware

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.FirmwareImage
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FirmwareFile
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.OtaFailure
import net.prototux.nothingeven.core.device.firmware.OtaPort
import net.prototux.nothingeven.core.device.firmware.OtaProgress
import net.prototux.nothingeven.core.device.firmware.OtaRequest
import net.prototux.nothingeven.core.device.firmware.RealFlash
import net.prototux.nothingeven.core.device.firmware.RealFlashDecision
import net.prototux.nothingeven.core.features.firmware.FirmwareDeps
import net.prototux.nothingeven.core.features.firmware.FirmwareFeature
import net.prototux.nothingeven.core.features.firmware.FirmwareState
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.sim.G2Svc
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.SimRecord
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.device.g2.firmware.EvenPackageInspector
import net.prototux.nothingeven.device.g2.firmware.OtaWire
import net.prototux.nothingeven.device.g2.firmware.SimOtaImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The P7 safety rule end to end: with `[firmware] real_flash_enabled = false`, nothing the app can do sends an OTA
 * frame (SIDs 192/193) to glasses the driver does not know to be the simulator. The glasses here are simulated, but
 * reached through a radio that is not the simulator's, which is exactly what the driver sees on real hardware.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RealFlashLockTest {
    @Test
    fun withTheFlagOffNoCodePathSendsAnOtaFrameToARealLink() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
        val notSim = object : BleCentral by world.central() {}
        val driver = G2Driver(notSim, pairing(glasses), NO_UNKNOWN_LOG, G2DriverConfig({ Duration.ZERO }, clock, clock))
        backgroundScope.launch { driver.run() }
        withTimeout(STEP) { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } && s.battery.isNotEmpty() } }
        val port = driver.port(OtaPort)!!
        assertEquals(FlashTarget.Hardware, port.target)

        // 1. The feature: prepare stops at the notice; confirming with the exact phrase changes nothing.
        val feature = FirmwareFeature(FirmwareDeps(OnePackage(IMAGE), EvenPackageInspector(), glasses = { driver }, realFlashEnabled = { false }))
        backgroundScope.launch { feature.run() }
        withTimeout(STEP) { feature.packages.first { it.isNotEmpty() } }
        feature.prepare(ID, FirmwareDevice.Glasses)
        val stopped = withTimeout(STEP) { feature.state.first { it is FirmwareState.RealFlashDisabled || it is FirmwareState.AwaitingConfirmation } }
        assertIs<FirmwareState.RealFlashDisabled>(stopped, "$stopped")
        feature.confirm(RealFlash.phrase(FirmwareDevice.Glasses, VERSION))
        delay(5.seconds)
        assertEquals(false, feature.flashing.value)

        // 2. The flag cannot authorize: RealFlash refuses whatever is typed.
        val phrase = RealFlash.phrase(FirmwareDevice.Glasses, VERSION)
        assertIs<RealFlashDecision.Refused>(RealFlash.authorize(configEnabled = false, expected = phrase, typed = phrase))

        // 3. The port itself, called directly without an authorization (the only thing the flag could have produced).
        val direct = withTimeout(STEP) { port.install(OtaRequest(FirmwareImage(VERSION, IMAGE), headerDecoded = true), null).toList() }
        assertEquals(OtaFailure.Refused, assertIs<OtaProgress.Failed>(direct.single()).failure)

        val otaFrames = world.env.log().filterIsInstance<SimRecord.Received>().filter { G2Svc.sid(it.service) in OTA_SIDS }
        assertEquals(emptyList(), otaFrames)
        assertEquals(0, glasses.ota.view.value.sessions)
    }

    @Test
    fun theRehearsalRigIsTheSimulatorAndInstallsThere() = runTest {
        val rig = SimFirmwareRig(backgroundScope, timeSource = testScheduler.timeSource)
        assertTrue(rig.connect(STEP))
        val port = rig.g2.port(OtaPort)!!
        assertEquals(FlashTarget.Simulator, port.target)
        assertEquals(FlashTarget.Simulator, rig.ringDfu.target)
        val out = withTimeout(STEP) { port.install(OtaRequest(FirmwareImage(VERSION, IMAGE), headerDecoded = false), null).toList() }
        assertIs<OtaProgress.Done>(out.last(), "$out")
        rig.close()
    }

    private class OnePackage(private val bytes: ByteArray) : FirmwarePackages {
        override suspend fun add(name: String, bytes: ByteArray) = stored()
        override suspend fun list() = listOf(stored())
        override suspend fun read(id: String) = FirmwareFile("g2.bin", bytes, ID, 0, null).takeIf { id == ID }
        override suspend fun delete(id: String) = Unit
        private fun stored() = StoredPackage(ID, "g2.bin", bytes.size.toLong(), Instant.fromEpochSeconds(0))
    }

    private fun pairing(glasses: GlassesSim) = object : PairingStore {
        private val p = Pairing(
            GlassesModel.G2,
            mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr),
            pairedAt = Instant.fromEpochSeconds(1_700_000_000),
        )

        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) = Unit
        override suspend fun clear() = Unit
    }

    private companion object {
        const val ID = "pkg"
        const val VERSION = "2.4.2.10"
        val IMAGE = SimOtaImage.build("G2", VERSION, ByteArray(3000) { 5 })
        val STEP = 120.seconds
        val OTA_SIDS = setOf(OtaWire.CMD_SID, OtaWire.DATA_SID)

        val NO_UNKNOWN_LOG = object : UnknownLog {
            override suspend fun record(frame: UnknownFrame) = Unit
        }
    }
}
