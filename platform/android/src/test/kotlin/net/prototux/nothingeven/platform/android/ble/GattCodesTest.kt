package net.prototux.nothingeven.platform.android.ble

import net.prototux.nothingeven.core.link.Phy
import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class GattCodesTest {
    @Test
    fun callbackStatusesMapToWriteStatuses() {
        assertEquals(WriteStatus.Ok, writeStatusOf(GattCodes.GATT_SUCCESS, 10, 20))
        assertEquals(WriteStatus.TooLong(30, 20), writeStatusOf(GattCodes.GATT_INVALID_ATTRIBUTE_LENGTH, 30, 20))
        assertEquals(WriteStatus.Failed(0x101, "GATT failure"), writeStatusOf(GattCodes.GATT_FAILURE, 10, 20))
        assertEquals(WriteStatus.Failed(42, "GATT status 42"), writeStatusOf(42, 10, 20))
    }

    @Test
    fun refusedStartsMapToWriteStatuses() {
        assertEquals(WriteStatus.NotConnected, startStatusOf(GattCodes.ERROR_DEVICE_NOT_CONNECTED))
        assertEquals(WriteStatus.NotConnected, startStatusOf(GattCodes.ERROR_PROFILE_SERVICE_NOT_BOUND))
        assertEquals(WriteStatus.NotConnected, startStatusOf(GattCodes.ERROR_BLUETOOTH_NOT_ENABLED))
        val busy = assertIs<WriteStatus.Failed>(startStatusOf(GattCodes.ERROR_GATT_WRITE_REQUEST_BUSY))
        assertEquals(201, busy.code)
        val legacy = assertIs<WriteStatus.Failed>(startStatusOf(GattCodes.START_REJECTED))
        assertEquals(-1, legacy.code)
    }

    @Test
    fun writeLimitsFollowTheMtuWithoutResponseOnly() {
        assertEquals(244, maxWriteLength(247, WriteMode.WithoutResponse))
        assertEquals(ATT_MAX_VALUE, maxWriteLength(247, WriteMode.WithResponse))
    }

    @Test
    fun phyCodes() {
        assertEquals(Phy.Le1M, phyOf(1))
        assertEquals(Phy.Le2M, phyOf(2))
        assertEquals(Phy.LeCoded, phyOf(3))
        assertNull(phyOf(5), "LE HDT (API 37) is not a PHY the link knows")
    }

    @Test
    fun disconnectReasonsAreNamed() {
        assertEquals("supervision timeout", disconnectName(0x08))
        assertEquals("GATT_ERROR (133)", disconnectName(133))
    }
}
