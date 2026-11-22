package net.prototux.nothingeven.platform.android.nav

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.nav.Fix
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.PositionSource
import net.prototux.nothingeven.platform.android.link.ForegroundType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ForegroundPositionsTest {
    private val gps = PositionSource { flowOf(Fix(LatLon(48.85, 2.35)), Fix(LatLon(48.86, 2.36))) }
    private val logs = mutableListOf<String>()

    @Test
    fun aTripHoldsTheLocationTypeWhileItFollowsTheGps() = runTest {
        val fg = ForegroundType()
        val applied = mutableListOf<Boolean>()
        fg.attach { applied += it; true }
        assertEquals(2, ForegroundPositions(gps, fg, logs::add).fixes().toList().size)
        assertEquals(listOf(true, false), applied)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun aRefusedTypeIsLoggedAndTheFixesStillFlow() = runTest {
        val fg = ForegroundType().apply { attach { false } }
        assertEquals(2, ForegroundPositions(gps, fg, logs::add).fixes().toList().size)
        assertTrue(logs.single().contains("refused the location service type"))
    }
}
