package net.prototux.nothingeven.ui

import net.prototux.nothingeven.ui.graph.PermissionTexts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PermissionTextsTest {
    @Test
    fun bluetoothIsRequiredAndTheOthersExplainTheirFeature() {
        assertTrue(PermissionTexts.item("android.permission.BLUETOOTH_CONNECT", granted = false).required)
        val mic = PermissionTexts.item("android.permission.RECORD_AUDIO", granted = true)
        assertFalse(mic.required)
        assertTrue(mic.granted)
        assertTrue("Conversate" in mic.why)
    }

    @Test
    fun anUnknownPermissionKeepsItsNameAndIsOptional() {
        val unknown = PermissionTexts.item("com.example.permission.READ_TASKS", granted = false)
        assertEquals("READ_TASKS", unknown.label)
        assertFalse(unknown.required)
    }
}
