package net.prototux.nothingeven.core.sim.firmware

import g2.ota_transmit.eOTATransmitRsp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.FirmwareImage
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.OtaFailure
import net.prototux.nothingeven.core.device.firmware.OtaPort
import net.prototux.nothingeven.core.device.firmware.OtaProgress
import net.prototux.nothingeven.core.device.firmware.OtaRequest
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.sim.G2Svc
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.SimRecord
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.device.g2.firmware.OtaWire
import net.prototux.nothingeven.device.g2.firmware.SimOtaImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The real G2 driver's OTA port against the simulated OTA service, in virtual time: every path end to end. */
@OptIn(ExperimentalCoroutinesApi::class)
class OtaOnSimTest {
    private class Rig(val world: SimWorld, val glasses: GlassesSim, val driver: G2Driver) {
        val port: OtaPort get() = assertNotNull(driver.port(OtaPort))
    }

    private val payload = ByteArray(5000) { (it * 7).toByte() }
    private val image = SimOtaImage.build("G2", "2.4.2.10", payload)
    private fun request(resumeFrom: Long = 0, bytes: ByteArray = image) = OtaRequest(FirmwareImage("2.4.2.10", bytes), false, resumeFrom)

    private suspend fun TestScope.rig(central: (SimWorld) -> BleCentral = { it.central() }): Rig {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
        val driver = G2Driver(central(world), pairing(glasses), NO_UNKNOWN_LOG, G2DriverConfig({ Duration.ZERO }, clock, clock))
        backgroundScope.launch { driver.run() }
        ready(driver)
        return Rig(world, glasses, driver)
    }

    private suspend fun ready(driver: G2Driver) =
        withTimeout(STEP) { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }

    private suspend fun Rig.install(r: OtaRequest = request()) = withTimeout(STEP) { port.install(r, null).toList() }

    @Test
    fun anUpdateRestartsBothLensesIntoTheNewVersion() = runTest {
        val r = rig()
        assertEquals(FlashTarget.Simulator, r.port.target)
        val out = r.install()
        assertEquals(OtaProgress.Done("2.4.2.10"), out.last())
        assertEquals(image.size.toLong(), out.filterIsInstance<OtaProgress.Transferring>().last().sent)
        withTimeout(STEP) { r.glasses.ota.view.first { it.installed == listOf("2.4.2.10") } }
        // The lenses come back and report the new firmware through the driver's revive.
        withTimeout(STEP) { r.driver.status.first { it.firmware == mapOf(Lens.Left to "2.4.2.10", Lens.Right to "2.4.2.10") } }
        ready(r.driver)
    }

    @Test
    fun everyScriptedAnswerEndsTheRunWithItsFailure() = runTest {
        val cases = listOf(
            Triple(OtaSimStep.Start, eOTATransmitRsp.OTA_RECV_RSP_UPDATING, OtaFailure.AlreadyUpdating),
            Triple(OtaSimStep.Start, eOTATransmitRsp.OTA_RECV_RSP_FAIL, OtaFailure.DeviceFailed),
            Triple(OtaSimStep.Information, eOTATransmitRsp.OTA_RECV_RSP_HEADER_ERR, OtaFailure.HeaderRejected),
            Triple(OtaSimStep.Information, eOTATransmitRsp.OTA_RECV_RSP_PATH_ERR, OtaFailure.PathRejected),
            Triple(OtaSimStep.Chunk, eOTATransmitRsp.OTA_RECV_RSP_TIMEOUT, OtaFailure.DeviceTimeout),
            Triple(OtaSimStep.Chunk, eOTATransmitRsp.OTA_RECV_RSP_FLASH_WRITE_ERR, OtaFailure.FlashWriteError),
            Triple(OtaSimStep.Chunk, eOTATransmitRsp.OTA_RECV_RSP_SYS_RESTART, OtaFailure.DeviceRestarted),
            Triple(OtaSimStep.Chunk, eOTATransmitRsp.OTA_RECV_RSP_NO_RESOURCES, OtaFailure.NoResources),
            Triple(OtaSimStep.ResultCheck, eOTATransmitRsp.OTA_RECV_RSP_CHECK_FAIL, OtaFailure.CheckFailed),
        )
        for ((step, code, failure) in cases) {
            val r = rig()
            // Chunks fail from the second one on, so a resumable failure has something to resume from.
            r.glasses.ota.answer(step, code.value, fromOffset = if (step == OtaSimStep.Chunk) CHUNK2 else 0)
            val failed = assertIs<OtaProgress.Failed>(r.install().last(), "$step $code")
            assertEquals(failure, failed.failure, "$step $code: ${failed.detail}")
            val expectedResume = when {
                !failure.resumable -> null
                step == OtaSimStep.Chunk -> CHUNK2
                else -> 0L
            }
            assertEquals(expectedResume, failed.resumeAt, "$step $code")
            assertTrue(r.glasses.ota.view.value.installed.isEmpty())
        }
    }

    @Test
    fun aCrcErrorIsResentAndThreeInARowEndTheRun() = runTest {
        val once = rig()
        once.glasses.ota.answer(OtaSimStep.Chunk, CRC, times = 1, fromOffset = CHUNK2)
        assertIs<OtaProgress.Done>(once.install().last())

        val always = rig()
        always.glasses.ota.answer(OtaSimStep.Chunk, CRC, times = 3, fromOffset = CHUNK2)
        val failed = assertIs<OtaProgress.Failed>(always.install().last())
        assertEquals(OtaFailure.CrcMismatch, failed.failure)
        assertEquals(CHUNK2, failed.resumeAt)
    }

    @Test
    fun theGlassesJudgeTheImageThemselves() = runTest {
        // Not a simulator image: the first chunk's header is refused.
        val foreign = rig()
        val header = assertIs<OtaProgress.Failed>(foreign.install(request(bytes = ByteArray(3000) { 1 })).last())
        assertEquals(OtaFailure.HeaderRejected, header.failure)

        // A simulator image with a broken payload passes the header and fails the whole-image check.
        val corrupt = image.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        val check = assertIs<OtaProgress.Failed>(rig().install(request(bytes = corrupt)).last())
        assertEquals(OtaFailure.CheckFailed, check.failure)
        assertEquals(null, check.resumeAt)

        val small = rig()
        small.glasses.ota.setCapacity(1000)
        assertEquals(OtaFailure.NoResources, assertIs<OtaProgress.Failed>(small.install().last()).failure)
    }

    @Test
    fun silenceIsANoReplyAndTheNextRunResumesWhereTheGlassesStand() = runTest {
        val r = rig()
        r.glasses.ota.mute(OtaSimStep.Chunk, fromOffset = CHUNK2 * 2)
        val failed = assertIs<OtaProgress.Failed>(r.install().last())
        assertEquals(OtaFailure.NoReply, failed.failure)
        val at = assertNotNull(failed.resumeAt)
        assertEquals(CHUNK2 * 2, at)
        val chunksBefore = r.glasses.ota.view.value.chunks

        val resumed = r.install(request(resumeFrom = at))
        assertIs<OtaProgress.Done>(resumed.last())
        assertEquals(at, resumed.filterIsInstance<OtaProgress.Transferring>().first().sent)
        // Only the rest was sent again: 5 chunks of 1024 for this image, two acknowledged before the silence.
        assertEquals(chunksBefore + 3, r.glasses.ota.view.value.chunks)
    }

    @Test
    fun aRestartDuringTheTransferLosesThePartialImage() = runTest {
        val r = rig()
        r.glasses.ota.restartDuringTransfer(CHUNK2 * 2)
        val failed = assertIs<OtaProgress.Failed>(r.install().last())
        assertEquals(OtaFailure.DeviceRestarted, failed.failure)
        assertEquals(CHUNK2 * 2, failed.resumeAt)
        withTimeout(STEP) { r.glasses.ota.view.first { it.phase == OtaSimPhase.Idle } }
        ready(r.driver)

        // The glasses answer offset 0: everything is sent again.
        val again = r.install(request(resumeFrom = CHUNK2 * 2))
        assertIs<OtaProgress.Done>(again.last())
        assertEquals(0L, again.filterIsInstance<OtaProgress.Transferring>().first().sent)
    }

    @Test
    fun anAbortedRunCanBeResumed() = runTest {
        val r = rig()
        val seen = withTimeout(STEP) {
            r.port.install(request(), null).takeWhile { !(it is OtaProgress.Transferring && it.sent >= CHUNK2 * 3) }.toList()
        }
        val acked = seen.filterIsInstance<OtaProgress.Transferring>().last().sent
        assertEquals(CHUNK2 * 2, acked)
        assertIs<OtaProgress.Done>(r.install(request(resumeFrom = acked)).last())
    }

    @Test
    fun onARealRadioThePortRefusesAndTheGlassesSeeNoOtaFrame() = runTest {
        // A central that is not the simulator's: the driver cannot tell it reaches the sim, so it is hardware.
        val r = rig { world -> object : BleCentral by world.central() {} }
        assertEquals(FlashTarget.Hardware, r.port.target)
        val out = r.install()
        val refused = assertIs<OtaProgress.Failed>(out.single())
        assertEquals(OtaFailure.Refused, refused.failure)
        val ota = r.world.env.log().filterIsInstance<SimRecord.Received>().filter { G2Svc.sid(it.service) in OTA_SIDS }
        assertEquals(emptyList(), ota)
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
        val STEP = 120.seconds
        val CHUNK2: Long = OtaWire.CHUNK.toLong()
        val CRC = eOTATransmitRsp.OTA_RECV_RSP_CRC_ERR.value
        val OTA_SIDS = setOf(OtaWire.CMD_SID, OtaWire.DATA_SID)

        val NO_UNKNOWN_LOG = object : UnknownLog {
            override suspend fun record(frame: UnknownFrame) = Unit
        }
    }
}
