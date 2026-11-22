package net.prototux.nothingeven.core.device.firmware

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RealFlashTest {
    private val phrase = RealFlash.phrase(FirmwareDevice.Glasses, "2.4.2.10")

    @Test
    fun thisBuildRefusesEvenWithTheFlagOnAndTheRightPhrase() {
        assertFalse(RealFlash.BUILD_ENABLED)
        val d = assertIs<RealFlashDecision.Refused>(RealFlash.authorize(configEnabled = true, expected = phrase, typed = phrase))
        assertEquals(listOf("real flashing is disabled in this build"), d.reasons)
    }

    @Test
    fun everyConditionIsRequired() {
        assertIs<RealFlashDecision.Refused>(RealFlash.decide(true, configEnabled = false, expected = phrase, typed = phrase))
        assertIs<RealFlashDecision.Refused>(RealFlash.decide(true, configEnabled = true, expected = phrase, typed = "FLASH GLASSES"))
        val all = assertIs<RealFlashDecision.Refused>(RealFlash.decide(false, configEnabled = false, expected = phrase, typed = ""))
        assertEquals(3, all.reasons.size)
    }

    @Test
    fun anAuthorizationWorksOnce() {
        val granted = assertIs<RealFlashDecision.Granted>(RealFlash.decide(true, configEnabled = true, expected = phrase, typed = " $phrase "))
        assertTrue(granted.authorization.consume())
        assertFalse(granted.authorization.consume())
    }

    @Test
    fun thePhraseNamesTheDeviceAndVersion() {
        assertEquals("FLASH GLASSES 2.4.2.10", phrase)
        assertEquals("FLASH RING UNKNOWN", RealFlash.phrase(FirmwareDevice.Ring, null))
    }

    @Test
    fun onlyASimulatedRadioIsTheSimulator() {
        assertEquals(FlashTarget.Simulator, flashTargetOf(object : SimulatedRadio {}))
        assertEquals(FlashTarget.Hardware, flashTargetOf(Any()))
    }
}
