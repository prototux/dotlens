package net.prototux.nothingeven.core.sim.navigate

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.navigate.Destination
import net.prototux.nothingeven.core.device.navigate.Gray4Image
import net.prototux.nothingeven.core.device.navigate.Guidance
import net.prototux.nothingeven.core.device.navigate.NavigationPort
import net.prototux.nothingeven.core.device.navigate.NavigationRequest
import net.prototux.nothingeven.core.device.navigate.TurnSign
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The real G2 driver's navigation port against the simulated Navigate (SID 8). */
class NavigateOnSimTest {
    private fun EvenAiRig.nav(): NavigationPort = assertNotNull(driver.port(NavigationPort))

    @Test
    fun aTripOnTheGlassesGuidanceMapsRerouteAndArrival() = runTest {
        val rig = connected()
        val port = rig.nav()
        val view = rig.glasses.navigate.view

        withTimeout(EvenAiRig.STEP) {
            assertEquals(PortResult.Ok, port.start())
            assertEquals(PortResult.Ok, port.guidance(Guidance(TurnSign.Left, "120 m", "Turn left onto Rue B", "7 min", "701 m", "13:07", "4.9 km/h")))
            val overview = port.overviewMapSize
            assertEquals(PortResult.Ok, port.overviewMap(Gray4Image(overview.width, overview.height, ByteArray(overview.width * overview.height) { 7 })))
            val mini = port.miniMapSize
            assertEquals(PortResult.Ok, port.miniMap(Gray4Image(mini.width, mini.height, ByteArray(mini.width * mini.height)), rotationDeg = 45))
            assertEquals(PortResult.Ok, port.recalculating())
            assertEquals(PortResult.Ok, port.arrived())
        }

        val v = view.value
        assertTrue(v.open)
        assertEquals(SimGuidance(3, "120 m", "Turn left onto Rue B", "7 min", "701 m", "13:07", "4.9 km/h", 1), v.guidance)
        assertEquals(SimMap(400, 240, 4, 48_118, rotation = 0, fragments = 12), v.overview)
        assertEquals(SimMap(120, 120, 4, 7_318, rotation = 45, fragments = 1), v.miniMap)
        assertEquals(1, v.recalculations)
        assertTrue(v.arrived)
        assertEquals(emptyList(), v.problems)
    }

    @Test
    fun theGlassesMenuAsksForDestinationsAndThePickComesBack() = runTest {
        val rig = connected()
        val port = rig.nav()
        val nav = rig.glasses.navigate

        val wanted = async { port.requests.first() }
        assertTrue(nav.openFromMenu())
        assertEquals(NavigationRequest.DestinationsWanted, withTimeout(10.seconds) { wanted.await() })

        withTimeout(EvenAiRig.STEP) { port.destinations(listOf(Destination("Home", true), Destination("Gare de Lyon", false))) }
        assertEquals(listOf("Home", "Gare de Lyon"), nav.view.value.destinations)
        assertEquals(listOf(true, false), nav.view.value.favorites)

        val picked = async { port.requests.first() }
        assertTrue(nav.pick(1))
        assertEquals(NavigationRequest.DestinationPicked(1, "Gare de Lyon"), withTimeout(10.seconds) { picked.await() })

        val exited = async { port.requests.first() }
        assertTrue(nav.exit())
        assertEquals(NavigationRequest.Exited, withTimeout(10.seconds) { exited.await() })
    }

    @Test
    fun theHeartbeatRunsWhileTheScreenIsOpen() = runTest {
        val rig = connected()
        val port = rig.nav()
        withTimeout(EvenAiRig.STEP) { port.start() }
        val before = rig.glasses.navigate.view.value.heartbeats
        withTimeout(EvenAiRig.STEP) { rig.glasses.navigate.view.first { it.heartbeats >= before + 2 } }
        withTimeout(EvenAiRig.STEP) { port.stop() }
        assertEquals(false, rig.glasses.navigate.view.value.open)
    }
}
