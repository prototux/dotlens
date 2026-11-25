package net.prototux.nothingeven.platform.android.dfu

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import net.prototux.nothingeven.core.device.FirmwareImage
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.RealFlashAuthorization
import net.prototux.nothingeven.core.device.firmware.RingDfuEngine
import net.prototux.nothingeven.core.device.firmware.RingDfuFailure
import net.prototux.nothingeven.core.device.firmware.RingDfuProgress
import no.nordicsemi.android.dfu.DfuBaseService
import no.nordicsemi.android.dfu.DfuProgressListenerAdapter
import no.nordicsemi.android.dfu.DfuServiceInitiator
import no.nordicsemi.android.dfu.DfuServiceListenerHelper
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * R1 ring DFU on Android through Nordic's Android-DFU-Library (decision D3; Nordic Secure DFU, buttonless, as the
 * official app's `nordic_dfu` does, REPORT_APP_ANALYSIS §17.3). Always [FlashTarget.Hardware], so in this version
 * [install] refuses before touching the ring: `RealFlash.BUILD_ENABLED` is false, and even with it on a run needs an
 * unused [RealFlashAuthorization]. The transfer below is the reviewed path for when the architect enables it (H7
 * step 2: re-flash the same version from a captured zip first).
 *
 * [service] is the app's subclass of [RingDfuServiceBase], declared in its manifest. While a DFU runs the app's own
 * ring driver should stay disconnected: the ring restarts into its bootloader and the library owns the link.
 */
class NordicRingDfu(
    private val context: Context,
    /** The paired ring's address, or null when none is paired. */
    private val ringAddress: () -> String?,
    private val service: Class<out DfuBaseService>,
) : RingDfuEngine {
    override val target: FlashTarget = FlashTarget.Hardware

    override fun install(image: FirmwareImage, authorization: RealFlashAuthorization?): Flow<RingDfuProgress> = flow {
        realFlashRefusal(authorization)?.let { return@flow emit(it) }
        val address = ringAddress() ?: return@flow emit(RingDfuProgress.Failed(RingDfuFailure.DeviceNotFound, null, "no ring is paired"))
        emitAll(transfer(image, address))
    }

    private fun transfer(image: FirmwareImage, address: String): Flow<RingDfuProgress> = callbackFlow {
        val zip = File.createTempFile("ring-dfu", ".zip", context.cacheDir).apply { writeBytes(image.bytes) }
        val finished = AtomicBoolean(false)
        fun end(last: RingDfuProgress) {
            finished.set(true)
            trySend(last)
            channel.close()
        }
        val listener = object : DfuProgressListenerAdapter() {
            override fun onDfuProcessStarting(deviceAddress: String) {
                trySend(RingDfuProgress.Starting)
            }

            override fun onEnablingDfuMode(deviceAddress: String) {
                trySend(RingDfuProgress.EnablingBootloader)
            }

            override fun onProgressChanged(deviceAddress: String, percent: Int, speed: Float, avgSpeed: Float, currentPart: Int, partsTotal: Int) {
                trySend(RingDfuProgress.Transferring(currentPart, partsTotal, percent))
            }

            override fun onFirmwareValidating(deviceAddress: String) {
                trySend(RingDfuProgress.Validating)
            }

            override fun onDfuCompleted(deviceAddress: String) = end(RingDfuProgress.Done)

            override fun onDfuAborted(deviceAddress: String) =
                end(RingDfuProgress.Failed(RingDfuFailure.Aborted, null, "the update was aborted"))

            override fun onError(deviceAddress: String, error: Int, errorType: Int, message: String?) =
                end(RingDfuProgress.Failed(NordicDfuErrors.failure(error, errorType), error, message ?: "DFU error $error"))
        }
        DfuServiceListenerHelper.registerProgressListener(context, listener, address)
        DfuServiceInitiator.createDfuNotificationChannel(context)
        // The options evenapp v1 used against the R1 (RingDfu.kt): buttonless entry, no bond kept, foreground service.
        val controller = DfuServiceInitiator(address)
            .setKeepBond(false)
            .setForeground(true)
            .setUnsafeExperimentalButtonlessServiceInSecureDfuEnabled(true)
            .setPrepareDataObjectDelay(PREPARE_DATA_OBJECT_DELAY_MS)
            .setZip(zip.path)
            .start(context, service)
        awaitClose {
            DfuServiceListenerHelper.unregisterProgressListener(context, listener)
            if (!finished.get()) controller.abort()
            zip.delete()
        }
    }.flowOn(Dispatchers.IO) // the temp file is written here

    private companion object {
        /** evenapp v1's value; Nordic recommends a delay for some SoftDevice versions. Unverified for the R1. */
        const val PREPARE_DATA_OBJECT_DELAY_MS = 300L
    }
}
