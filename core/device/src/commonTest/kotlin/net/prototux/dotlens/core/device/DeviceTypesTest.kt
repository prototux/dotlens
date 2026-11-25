package net.prototux.nothingeven.core.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DeviceTypesTest {
    @Test
    fun portKeysAreTheCompanionObjects() {
        val caps = Capabilities(GlassesModel.G2, ports = setOf(EvenAiPort, TextPort))
        assertTrue(caps.supports(EvenAiPort))
        assertFalse(caps.supports(RawPort))
        assertEquals("evenAi", EvenAiPort.name)
    }

    @Test
    fun forwardedInputIsAGlassesEvent() {
        val e: GlassesEvent = ForwardedInput.ListSelect(container = 2, index = 4)
        assertTrue(e is ForwardedInput)
    }

    @Test
    fun byteCarryingEventsCompareByContent() {
        assertEquals(GlassesEvent.Unknown(0x91, 0, byteArrayOf(1)), GlassesEvent.Unknown(0x91, 0, byteArrayOf(1)))
        assertNotEquals(GlassesEvent.Unknown(0x91, 0, byteArrayOf(1)), GlassesEvent.Unknown(0x91, 1, byteArrayOf(1)))
        assertEquals(RawFrame(0xe0, byteArrayOf(9), Lens.Right), RawFrame(0xe0, byteArrayOf(9), Lens.Right))
    }
}
