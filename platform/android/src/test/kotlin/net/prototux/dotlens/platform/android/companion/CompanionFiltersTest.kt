package net.prototux.dotlens.platform.android.companion

import net.prototux.dotlens.core.link.BdAddr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompanionFiltersTest {
    private val right = BdAddr.of("02:00:00:D4:DE:80")

    @Test
    fun theGlassesAreLookedForByTheRightLensAddressAndName() {
        val filters = CompanionFilters.glasses(right)
        assertEquals(FilterSpec.LeAddress("02:00:00:D4:DE:80"), filters[0])
        val name = Regex((filters[1] as FilterSpec.LeName).pattern)
        // v1's capture: `Even G2_32_R_D4DE80` at 02:00:00:D4:DE:80.
        assertTrue(name.matches("Even G2_32_R_D4DE80"))
        assertTrue(name.matches("even g2_7_r_d4de80"), "any case")
        assertFalse(name.matches("Even G2_32_L_D4DE80"), "not the left lens")
        assertFalse(name.matches("Even G2_32_R_D4DE81"), "not another pair")
        assertFalse(name.matches("Even G2_32_R_D4DE80x"))
        assertTrue(name.matches("Even G1_45_R_92333"), "a G1 name carries no address")
        assertFalse(name.matches("Even G1_45_L_92333"))
    }

    @Test
    fun theBondedRingIsFoundAmongBondedDevicesFirst() {
        val ring = BdAddr.of("C4:11:22:33:44:55")
        assertEquals(listOf(FilterSpec.BondedAddress(ring.value), FilterSpec.LeAddress(ring.value)), CompanionFilters.ring(ring))
    }
}

class CompanionApiTest {
    @Test
    fun dialogResultsMapToTheirEnd() {
        assertEquals(DialogEnd.Associated, CompanionApi.end(-1))
        assertEquals(DialogEnd.Declined, CompanionApi.end(0), "dismissed or screen locked")
        assertEquals(DialogEnd.Declined, CompanionApi.end(1))
        assertEquals(DialogEnd.NotFound, CompanionApi.end(2))
        assertEquals(DialogEnd.Failed, CompanionApi.end(3))
        assertEquals(DialogEnd.Failed, CompanionApi.end(4))
    }

    @Test
    fun presenceIsObservedByIdFromApi36AndAppearanceStartsTheLink() {
        assertFalse(CompanionApi.observesById(35))
        assertTrue(CompanionApi.observesById(36))
        assertFalse(CompanionApi.hasAssociationInfo(32))
        assertTrue(CompanionApi.hasAssociationInfo(33))
        assertTrue(CompanionApi.appeared(CompanionApi.EVENT_BLE_APPEARED))
        assertTrue(CompanionApi.appeared(CompanionApi.EVENT_BT_CONNECTED))
        assertFalse(CompanionApi.appeared(CompanionApi.EVENT_BLE_DISAPPEARED))
        assertFalse(CompanionApi.appeared(CompanionApi.EVENT_ASSOCIATION_REMOVED))
    }
}
