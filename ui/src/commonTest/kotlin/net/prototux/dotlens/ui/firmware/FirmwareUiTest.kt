package net.prototux.nothingeven.ui.firmware

import net.prototux.nothingeven.core.device.Lens
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FirmwareUiTest {
    @Test
    fun lensesDifferOnlyWhenTheirReleasesDo() {
        // The fourth part differs per lens on every capture, as on the simulator.
        assertFalse(FirmwareUi(lenses = mapOf(Lens.Left to "2.2.2.202", Lens.Right to "2.2.2.208")).lensesDiffer)
        assertTrue(FirmwareUi(lenses = mapOf(Lens.Left to "2.2.2.202", Lens.Right to "2.3.0.10")).lensesDiffer)
        assertFalse(FirmwareUi(lenses = mapOf(Lens.Left to "2.2.2.202", Lens.Right to null)).lensesDiffer)
    }
}
