package net.prototux.nothingeven.ui

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.ui.devices.Discovery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiscoveryTest {
    private fun advert(addr: String, name: String?, rssi: Int = -60) = Advert(BdAddr.of(addr), name, rssi)

    @Test
    fun lensesWithTheSamePairKeyFormOnePair() {
        // Real names carry each lens's own MAC tail, so only the "32" is shared (v1 REPORT_BLE_PROTOCOL.md).
        val l = advert("02:00:00:D4:DE:7F", "Even G2_32_L_D4DE7F")
        val r = advert("02:00:00:D4:DE:80", "Even G2_32_R_D4DE80")
        val found = Discovery.group(listOf(r, l))

        assertEquals(1, found.glasses.size)
        val pair = found.glasses.single()
        assertEquals("32", pair.pairKey)
        assertEquals(l, pair.left)
        assertEquals(r, pair.right)
        assertTrue(pair.complete)
    }

    @Test
    fun theStrongestAdvertWinsPerSideAndCompletePairsComeFirst() {
        val weakL = advert("02:00:00:00:00:01", "Even G2_32_L_000001", rssi = -90)
        val strongL = advert("02:00:00:00:00:02", "Even G2_32_L_000002", rssi = -40)
        val r = advert("02:00:00:00:00:03", "Even G2_32_R_000003")
        val lonely = advert("02:00:00:00:00:04", "Even G2_17_L_000004", rssi = -30)
        val found = Discovery.group(listOf(weakL, lonely, strongL, r))

        assertEquals(listOf("32", "17"), found.glasses.map { it.pairKey })
        assertEquals(strongL, found.glasses[0].left)
        assertFalse(found.glasses[1].complete)
        assertNull(found.glasses[1].right)
    }

    @Test
    fun ringsAndOthersAreSeparated() {
        val ring = advert("02:00:00:00:03:01", "Even R1_SIM001")
        val ring2 = advert("02:00:00:00:03:02", "Smart ring")
        val tv = advert("02:00:00:00:04:01", "Living room TV")
        val nameless = advert("02:00:00:00:04:02", null)
        val malformed = advert("02:00:00:00:04:03", "Even G2 L")
        val found = Discovery.group(listOf(tv, ring, ring2, nameless, malformed))

        assertEquals(setOf(ring, ring2), found.rings.toSet())
        assertEquals(setOf(tv, nameless, malformed), found.other.toSet())
        assertTrue(found.glasses.isEmpty())
    }

    @Test
    fun nameParsing() {
        assertEquals(Lens.Left, Discovery.lensOf("Even G2_32_L_SIM001"))
        assertEquals(Lens.Right, Discovery.lensOf("Even G2_32_R_SIM001"))
        assertNull(Discovery.lensOf("Even G2"))
        assertEquals("32", Discovery.pairKey("Even G2_32_R_SIM001"))
        assertNull(Discovery.pairKey("Even G2_32"))
    }
}
