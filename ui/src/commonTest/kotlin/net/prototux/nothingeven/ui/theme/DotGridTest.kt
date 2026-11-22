package net.prototux.nothingeven.ui.theme

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DotGridTest {
    @Test
    fun theGridIsCentredWithEqualMargins() {
        // 50 px wide at pitch 16: dots at 1, 17, 33, 49 (margins of 1 px each side).
        val centres = dotGridCentres(width = 50f, height = 16f, pitch = 16f)
        assertEquals(listOf(1f, 17f, 33f, 49f), centres.filter { it.y == 0f }.map { it.x })
        assertEquals(listOf(0f, 16f), centres.map { it.y }.distinct())
    }

    @Test
    fun everyDotIsInsideTheArea() {
        val centres = dotGridCentres(width = 1080f, height = 2400f, pitch = 42f)
        assertTrue(centres.all { it.x in 0f..1080f && it.y in 0f..2400f })
        assertEquals((1080 / 42 + 1) * (2400 / 42 + 1), centres.size)
    }

    @Test
    fun anEmptyAreaHasNoDots() {
        assertEquals(emptyList<Offset>(), dotGridCentres(0f, 100f, 16f))
    }

    @Test
    fun aZeroPitchIsRefused() {
        assertFailsWith<IllegalArgumentException> { dotGridCentres(100f, 100f, 0f) }
    }
}
