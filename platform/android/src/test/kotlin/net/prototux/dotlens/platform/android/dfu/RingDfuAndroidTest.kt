package net.prototux.nothingeven.platform.android.dfu

import net.prototux.nothingeven.core.device.firmware.RingDfuFailure
import no.nordicsemi.android.dfu.DfuBaseService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RingDfuAndroidTest {
    @Test
    fun aRealRingDfuIsRefusedInThisBuild() {
        val refused = realFlashRefusal(authorization = null)
        assertEquals(RingDfuFailure.Refused, refused?.failure)
        assertTrue("disabled in this build" in refused!!.detail, refused.detail)
    }

    @Test
    fun libraryErrorsMapByTypeThenByCode() {
        assertEquals(RingDfuFailure.DeviceRejected, NordicDfuErrors.failure(0x2005, DfuBaseService.ERROR_TYPE_DFU_REMOTE))
        assertEquals(RingDfuFailure.LinkLost, NordicDfuErrors.failure(133, DfuBaseService.ERROR_TYPE_COMMUNICATION_STATE))
        assertEquals(RingDfuFailure.InvalidPackage, NordicDfuErrors.failure(DfuBaseService.ERROR_FILE_INVALID, DfuBaseService.ERROR_TYPE_OTHER))
        assertEquals(RingDfuFailure.LinkLost, NordicDfuErrors.failure(DfuBaseService.ERROR_DEVICE_DISCONNECTED, DfuBaseService.ERROR_TYPE_OTHER))
        assertEquals(RingDfuFailure.DeviceNotFound, NordicDfuErrors.failure(DfuBaseService.ERROR_BLUETOOTH_DISABLED, DfuBaseService.ERROR_TYPE_OTHER))
        assertEquals(RingDfuFailure.Failed, NordicDfuErrors.failure(1, DfuBaseService.ERROR_TYPE_OTHER))
    }
}
