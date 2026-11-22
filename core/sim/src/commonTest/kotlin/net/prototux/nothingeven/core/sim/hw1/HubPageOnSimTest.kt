package net.prototux.nothingeven.core.sim.hw1

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.Rect
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.sim.hw1.Hw1Rig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Hardware test 1: Pong drew its first frame, then nothing moved and no swipe arrived. The firmware's 0d-01
 * announcements (sent around the launch, head-up and wear) closed the page in the driver (I112).
 */
class HubPageOnSimTest {
    private val status = Container.Text(1, "status", Rect(0, 0, 576, 48), "score 0", captureEvents = true)
    private val court = Container.Image(2, "court", Rect(224, 100, 128, 60))

    @Test
    fun aPageKeepsUpdatingThroughSyncInfoAnnouncements() = runTest {
        val r = connected()
        val surface = assertIs<OpenResult.Opened>(r.driver.openSurface(SurfaceSpec("pong", listOf(status, court), appToken = 10000))).surface
        delay(1.seconds) // the launch's 0d-01 arrives ~150 ms after the ack
        assertEquals(PortResult.Ok, surface.text(1, "score 1"))
        assertTrue(r.glasses.headUp())
        assertTrue(r.glasses.setWorn(true))
        delay(1.seconds)
        assertEquals(PortResult.Ok, surface.text(1, "score 2"))
        assertEquals("score 2", assertNotNull(r.glasses.view.value.hub).text(1))
        val announcements = r.logs.filter { "] sync_info " in it }
        assertEquals(3, announcements.size, "$announcements")
        assertTrue(announcements.any { "(bg absent, fg absent)" in it })
        assertTrue(announcements.any { "(bg 1, fg 3)" in it })
        assertTrue(r.logs.none { "page closed" in it })
        assertTrue(r.logs.any { "surface: create page (token 10000): reply" in it && "accepted" in it }, "${r.logs}")
    }
}
