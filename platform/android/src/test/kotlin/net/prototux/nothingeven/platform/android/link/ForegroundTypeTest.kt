package net.prototux.nothingeven.platform.android.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ForegroundTypeTest {
    private val applied = mutableListOf<Boolean>()

    @Test
    fun withoutARunningServiceTheMicIsRefused() {
        assertFalse(ForegroundType().begin())
    }

    @Test
    fun overlappingCapturesShareOneSwitch() {
        val mic = ForegroundType().apply { attach { applied += it; true } }
        assertTrue(mic.begin())
        assertTrue(mic.begin())
        mic.end()
        assertEquals(listOf(true), applied, "still one capture running")
        mic.end()
        mic.end() // unmatched: ignored
        assertEquals(listOf(true, false), applied)
    }

    @Test
    fun aRefusedTypeIsReportedAndNotCounted() {
        var accept = false
        val mic = ForegroundType().apply { attach { applied += it; accept } }
        assertFalse(mic.begin(), "e.g. a background start on Android 14+")
        mic.end()
        assertEquals(listOf(true), applied, "nothing to take back")
        accept = true
        assertTrue(mic.begin())
    }

    @Test
    fun aDetachedServiceForgetsItsCaptures() {
        val mic = ForegroundType().apply { attach { applied += it; true } }
        assertTrue(mic.begin())
        mic.detach()
        mic.end()
        assertEquals(listOf(true), applied)
        assertFalse(mic.begin())
    }
}
