package net.prototux.nothingeven.platform.android.ble

import net.prototux.nothingeven.core.link.BdAddr
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Ring diagnosis cause 3: a random static ring address dialled as public never reconnects after a restart. */
class AddressTypesTest {
    private val ring = BdAddr.of("C2:00:00:C3:F0:B8") // the official capture's R1 (G2_BLE_PROTOCOL.md §1.1)

    @Test
    fun onlyAHintedDeviceWithTheTopBitsSetIsDialledAsRandomOnAndroid13AndLater() {
        assertTrue(AddressTypes.looksRandomStatic(ring))
        assertTrue(AddressTypes.dialAsRandom(ring, mayBeRandomStatic = true, sdk = 33))
        assertFalse(AddressTypes.dialAsRandom(ring, mayBeRandomStatic = true, sdk = 32), "no getRemoteLeDevice before 13")
        assertFalse(AddressTypes.dialAsRandom(ring, mayBeRandomStatic = false, sdk = 37), "glasses: type unknown, dialled as before")
        assertFalse(AddressTypes.dialAsRandom(BdAddr.of("02:00:00:C3:F0:B8"), mayBeRandomStatic = true, sdk = 37))
        assertFalse(AddressTypes.looksRandomStatic(BdAddr.of("80:00:00:00:00:01")), "0b10: not static")
    }
}
