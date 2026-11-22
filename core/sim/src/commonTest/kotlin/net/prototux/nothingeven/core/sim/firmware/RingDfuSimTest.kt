package net.prototux.nothingeven.core.sim.firmware

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.FirmwareImage
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.RingDfuFailure
import net.prototux.nothingeven.core.device.firmware.RingDfuProgress
import net.prototux.nothingeven.core.sim.RingSim
import net.prototux.nothingeven.core.sim.RingSimConfig
import net.prototux.nothingeven.core.sim.SimWorld
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class RingDfuSimTest {
    /** Only the zip signature matters to the sim. */
    private val zip = FirmwareImage("2.2.1.0001", byteArrayOf(0x50, 0x4B, 3, 4) + ByteArray(100))

    @Test
    fun anUpdateRunsEveryPartAndTheRingReportsTheNewVersion() = runTest {
        val ring = RingSim(SimWorld(backgroundScope, testScheduler.timeSource))
        val dfu = RingDfuSim(ring, parts = 2)
        assertEquals(FlashTarget.Simulator, dfu.target)
        val out = dfu.install(zip, null).toList()
        assertEquals(listOf(RingDfuProgress.Starting, RingDfuProgress.EnablingBootloader), out.take(2))
        val transfer = out.filterIsInstance<RingDfuProgress.Transferring>()
        assertEquals(22, transfer.size)
        assertEquals(RingDfuProgress.Transferring(2, 2, 100), transfer.last())
        assertEquals(listOf(RingDfuProgress.Validating, RingDfuProgress.Done), out.takeLast(2))
        assertEquals("2.2.1.0001", ring.firmware)
    }

    @Test
    fun anInjectedFailureEndsTheRunAndKeepsTheOldFirmware() = runTest {
        val ring = RingSim(SimWorld(backgroundScope, testScheduler.timeSource))
        val dfu = RingDfuSim(ring)
        dfu.failAt(40, RingDfuFailure.LinkLost, code = 4096)
        val failed = assertIs<RingDfuProgress.Failed>(dfu.install(zip, null).toList().last())
        assertEquals(RingDfuFailure.LinkLost to 4096, failed.failure to failed.code)
        assertEquals(RingSimConfig().firmware, ring.firmware)
        // The fault fires once: the next run goes through.
        assertIs<RingDfuProgress.Done>(dfu.install(zip, null).toList().last())
    }

    @Test
    fun anInterruptedUpdateLeavesTheRingInItsBootloaderUntilARunFinishes() = runTest {
        val ring = RingSim(SimWorld(backgroundScope, testScheduler.timeSource))
        val dfu = RingDfuSim(ring)
        dfu.failAt(60, RingDfuFailure.LinkLost)
        assertIs<RingDfuProgress.Failed>(dfu.install(zip, null).toList().last())
        assertTrue(dfu.inBootloader())
        assertFalse(ring.env.locked { ring.connectable() }, "the app cannot connect to a ring in its bootloader")
        assertEquals(RingSimConfig().firmware, ring.firmware)

        val again = dfu.install(zip, null).toList()
        assertFalse(RingDfuProgress.EnablingBootloader in again, "already in the bootloader: straight to the transfer")
        assertEquals(RingDfuProgress.Done, again.last())
        assertFalse(dfu.inBootloader())
        assertTrue(ring.env.locked { ring.connectable() })
        assertEquals("2.2.1.0001", ring.firmware)
    }

    @Test
    fun cancellingDuringTheTransferAlsoLeavesTheBootloader() = runTest {
        val ring = RingSim(SimWorld(backgroundScope, testScheduler.timeSource))
        val dfu = RingDfuSim(ring)
        val sending = CompletableDeferred<Unit>()
        val run = launch { dfu.install(zip, null).collect { if (it is RingDfuProgress.Transferring) sending.complete(Unit) } }
        sending.await()
        run.cancel()
        run.join()
        assertTrue(dfu.inBootloader())
        assertIs<RingDfuProgress.Done>(dfu.install(zip, null).toList().last())
        assertFalse(dfu.inBootloader())
    }

    @Test
    fun itRefusesWhatIsNotAZipAndARingThatDoesNotAnswer() = runTest {
        val ring = RingSim(SimWorld(backgroundScope, testScheduler.timeSource), RingSimConfig(sleepAfterIdle = 1.seconds))
        val dfu = RingDfuSim(ring)
        val notZip = assertIs<RingDfuProgress.Failed>(dfu.install(FirmwareImage("x", ByteArray(10)), null).toList().single())
        assertEquals(RingDfuFailure.InvalidPackage, notZip.failure)
        delay(2.seconds)
        assertTrue(ring.isAsleep())
        val asleep = assertIs<RingDfuProgress.Failed>(dfu.install(zip, null).toList().single())
        assertEquals(RingDfuFailure.DeviceNotFound, asleep.failure)
    }

    @Test
    fun oneRunAtATime() = runTest {
        val ring = RingSim(SimWorld(backgroundScope, testScheduler.timeSource))
        val dfu = RingDfuSim(ring)
        val started = CompletableDeferred<Unit>()
        val first = launch { dfu.install(zip, null).collect { started.complete(Unit) } }
        started.await()
        assertEquals(RingDfuFailure.Busy, assertIs<RingDfuProgress.Failed>(dfu.install(zip, null).toList().single()).failure)
        first.cancel()
    }
}
