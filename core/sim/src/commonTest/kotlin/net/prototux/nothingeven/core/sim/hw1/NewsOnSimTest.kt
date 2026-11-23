package net.prototux.nothingeven.core.sim.hw1

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.DashboardPort
import net.prototux.nothingeven.core.device.DashboardWidget
import net.prototux.nothingeven.core.device.Headline
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.sim.hw1.Hw1Rig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Hardware test 1: "dashboard: news push failed: the glasses offer no news slots" on every push (I114). */
class NewsOnSimTest {
    @Test
    fun newsGoesOutAlthoughTheGlassesReportZeroStoredNews() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(DashboardPort))
        val headlines = List(7) { Headline("Title $it", "Source", "Body $it") }
        assertEquals(PortResult.Ok, port.push(listOf(DashboardWidget.News(headlines))))
        assertEquals(5, r.glasses.view.value.dashboard.news.size)
        assertEquals(0, r.glasses.view.value.dashboard.clears, "no clear-all")
        assertTrue(r.logs.any { "the glasses report no stored news" in it || "report 0 stored news" in it }, "${r.logs}")
    }
}
