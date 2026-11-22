package net.prototux.nothingeven.platform.android.ble

import net.prototux.nothingeven.core.link.BdAddr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScannedDevicesTest {
    private fun addr(n: Int) = BdAddr.of("02:00:00:D4:DE:%02X".format(n))

    @Test
    fun theNewestSightingWinsAndTheOldestIsDropped() {
        val seen = ScannedDevices<String>(capacity = 2)
        seen.saw(addr(1), "lens, first scan")
        seen.saw(addr(2), "ring")
        seen.saw(addr(1), "lens, second scan") // refreshes the lens, so the ring is now the oldest
        seen.saw(addr(3), "other")
        assertEquals("lens, second scan", seen[addr(1)])
        assertNull(seen[addr(2)])
        assertEquals("other", seen[addr(3)])
    }

    @Test
    fun anAddressNoScanSawHasNoHandle() {
        assertNull(ScannedDevices<String>()[addr(9)])
    }
}
