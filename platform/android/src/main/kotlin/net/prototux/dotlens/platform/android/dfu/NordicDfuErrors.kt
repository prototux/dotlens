package net.prototux.nothingeven.platform.android.dfu

import net.prototux.nothingeven.core.device.firmware.RingDfuFailure
import no.nordicsemi.android.dfu.DfuBaseService

/** Nordic DFU library errors (`DfuProgressListener.onError` error and errorType) to [RingDfuFailure]. */
internal object NordicDfuErrors {
    fun failure(error: Int, errorType: Int): RingDfuFailure = when (errorType) {
        DfuBaseService.ERROR_TYPE_DFU_REMOTE -> RingDfuFailure.DeviceRejected
        DfuBaseService.ERROR_TYPE_COMMUNICATION_STATE, DfuBaseService.ERROR_TYPE_COMMUNICATION -> RingDfuFailure.LinkLost
        else -> when (error) {
            DfuBaseService.ERROR_FILE_NOT_FOUND, DfuBaseService.ERROR_FILE_INVALID, DfuBaseService.ERROR_FILE_ERROR,
            DfuBaseService.ERROR_FILE_IO_EXCEPTION, DfuBaseService.ERROR_FILE_TYPE_UNSUPPORTED,
            DfuBaseService.ERROR_INIT_PACKET_REQUIRED, DfuBaseService.ERROR_FILE_SIZE_INVALID -> RingDfuFailure.InvalidPackage
            DfuBaseService.ERROR_DEVICE_DISCONNECTED -> RingDfuFailure.LinkLost
            DfuBaseService.ERROR_BLUETOOTH_DISABLED, DfuBaseService.ERROR_SERVICE_NOT_FOUND -> RingDfuFailure.DeviceNotFound
            else -> RingDfuFailure.Failed
        }
    }
}
