package net.prototux.nothingeven.core.sim.firmware

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import net.prototux.nothingeven.core.device.FirmwareImage
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.RealFlashAuthorization
import net.prototux.nothingeven.core.device.firmware.RingDfuEngine
import net.prototux.nothingeven.core.device.firmware.RingDfuFailure
import net.prototux.nothingeven.core.device.firmware.RingDfuProgress
import net.prototux.nothingeven.core.sim.RingSim
import net.prototux.nothingeven.core.sim.SimRecord
import net.prototux.nothingeven.core.sim.SimTimings
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Nordic Secure DFU against a [RingSim], modelled at the engine level (the layer Nordic's library sits at on
 * Android) rather than byte by byte on the DFU service: the ring must answer, it restarts into its bootloader
 * (the link drops), each of [parts] goes through 0-100 %, then it validates, restarts into the new firmware and
 * reports [FirmwareImage.version] in Device Information. [failAt] injects the failure a real transfer can end with.
 *
 * An update that stops after the restart into the bootloader (a failure, or the user cancelling) leaves the ring
 * there, as a single-bank Nordic bootloader does: the ring does not run its firmware, so the app's ring driver
 * cannot connect, until an update is run again to the end. That run goes straight to the transfer (the ring is
 * already in its bootloader) and the ring keeps its old version until it finishes.
 */
class RingDfuSim(private val ring: RingSim, private val parts: Int = 1) : RingDfuEngine {
    override val target: FlashTarget = FlashTarget.Simulator

    private class Fault(val part: Int, val percent: Int, val failure: RingDfuFailure, val code: Int?)

    private var fault: Fault? = null
    private val running = Mutex()

    /** The next run fails in [part] once it reaches [percent]. [code] stands for the DFU library's error number. */
    suspend fun failAt(percent: Int, failure: RingDfuFailure = RingDfuFailure.DeviceRejected, code: Int? = null, part: Int = 1) =
        ring.env.locked { fault = Fault(part, percent, failure, code) }

    /** Sim-only: whether an interrupted update left the ring in its bootloader. */
    suspend fun inBootloader(): Boolean = ring.env.locked { ring.inBootloader }

    override fun install(image: FirmwareImage, authorization: RealFlashAuthorization?): Flow<RingDfuProgress> = flow {
        if (!running.tryLock()) return@flow emit(RingDfuProgress.Failed(RingDfuFailure.Busy, null, "another update is running"))
        try {
            transfer(image)
        } finally {
            running.unlock()
        }
    }

    private suspend fun FlowCollector<RingDfuProgress>.transfer(image: FirmwareImage) {
        if (!isZip(image.bytes)) return emit(RingDfuProgress.Failed(RingDfuFailure.InvalidPackage, null, "not a DFU zip"))
        // The bootloader answers DFU only; the app's link test (reachable) does not apply to it.
        val again = inBootloader()
        if (!again && !ring.env.locked { ring.reachable() }) {
            return emit(RingDfuProgress.Failed(RingDfuFailure.DeviceNotFound, null, "the ring does not answer (asleep or away)"))
        }
        emit(RingDfuProgress.Starting)
        delay(STEP)
        if (!again) {
            emit(RingDfuProgress.EnablingBootloader)
            enterBootloader()
            delay(BOOTLOADER)
        }
        for (part in 1..parts) {
            for (percent in 0..100 step PERCENT_STEP) {
                val f = ring.env.locked { fault?.takeIf { it.part == part && percent >= it.percent }?.also { fault = null } }
                if (f != null) return emit(RingDfuProgress.Failed(f.failure, f.code, "injected failure in part $part at $percent %"))
                emit(RingDfuProgress.Transferring(part, parts, percent))
                delay(STEP)
            }
        }
        emit(RingDfuProgress.Validating)
        delay(STEP)
        ring.env.locked {
            ring.firmware = image.version
            ring.inBootloader = false
            note("restarting into firmware ${image.version}")
            ring.dropAll(SimTimings.HCI_REMOTE_USER_TERMINATED, "restarting into firmware ${image.version}")
        }
        emit(RingDfuProgress.Done)
    }

    /** The buttonless jump: the app's links drop and the ring stays in its bootloader until a run finishes. */
    private suspend fun enterBootloader() = ring.env.locked {
        ring.inBootloader = true
        note("restarting into the DFU bootloader")
        ring.dropAll(SimTimings.HCI_REMOTE_USER_TERMINATED, "restarting into the DFU bootloader")
    }

    /** Caller holds the env lock. */
    private fun note(what: String) = ring.env.record(SimRecord.Note(ring.env.now(), ring.addr, "DFU: $what"))

    private fun isZip(b: ByteArray) = b.size >= 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte()

    private companion object {
        const val PERCENT_STEP = 10

        /** Ours: the pace of the simulated transfer. */
        val STEP: Duration = 100.milliseconds
        val BOOTLOADER: Duration = 1.seconds
    }
}
