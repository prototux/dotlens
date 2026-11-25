package net.prototux.nothingeven.core.features.navigate

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.navigate.MapSize
import net.prototux.nothingeven.core.device.navigate.TurnSign
import net.prototux.nothingeven.core.features.evenai.LocalTime
import net.prototux.nothingeven.core.features.navigate.map.Dither
import net.prototux.nothingeven.core.features.navigate.map.MapPainter
import net.prototux.nothingeven.core.features.navigate.map.MapRenderer
import net.prototux.nothingeven.core.providers.nav.LatLon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class MapAndFormatTest {
    private val utc = LocalTime { kotlin.time.Duration.ZERO }

    @Test
    fun guidanceLinesFollowV1sFormats() {
        val f = GuidanceFormat(imperial = false, local = utc)
        val step = NavUpdate.Step(TurnSign.Left, toTurn = 104.0, road = "Turn left onto Rue B", remaining = 1530.0, timeLeft = 7.minutes, speed = 1.35)
        val g = f.guidance(step, Instant.parse("2026-11-22T13:00:00Z"), workMethod = 1)

        assertEquals("100 m", g.distance) // rounded to 10 m
        assertEquals("1.5 km", g.remainingDistance)
        assertEquals("7 min", g.remainingTime)
        assertEquals("13:07", g.eta)
        assertEquals("4.9 km/h", g.speed)
        assertEquals("1 h 15 min", f.duration(75.minutes))
        assertEquals("2 h 0 min", f.duration(2.hours))
    }

    @Test
    fun imperialUnitsAndUnknownValuesAreEmpty() {
        val f = GuidanceFormat(imperial = true, local = utc)
        assertEquals("328 ft", f.distance(100.0))
        assertEquals("1.0 mi", f.distance(1609.34))
        assertEquals("3.0 mph", f.speed(1.341))
        val g = f.guidance(NavUpdate.Step(TurnSign.Right, 20.0, "Main St"), Instant.parse("2026-11-22T13:00:00Z"), 1)
        assertEquals("", g.eta)
        assertEquals("", g.remainingDistance)
        assertEquals("", g.speed)
    }

    @Test
    fun theMiniMapHasTheGlassesSizeAndSixteenLevels() = runTest {
        val tiles = StripeTiles()
        val img = MapRenderer(tiles).render(MapSize(120, 120), MapRenderer.Frame(TestRoute.A, zoom = 17), TestRoute.route.line, TestRoute.A)

        assertEquals(120, img.width)
        assertEquals(120, img.height)
        assertEquals(120 * 120, img.levels.size)
        assertTrue(img.levels.all { it in 0..15 }, "4-bit levels only")
        // The tiles' dominant gray (background) is black; the brighter stripes ("roads") and the route are lit.
        assertTrue(img.levels.count { it.toInt() == 0 } > img.levels.size / 2)
        assertTrue(img.levels.count { it.toInt() == 15 } > img.levels.size / 20)
        assertTrue(tiles.fetched in 1..4)
    }

    @Test
    fun thePositionIsInTheMiddleAndTheRouteRunsTowardsTheHeading() = runTest {
        val size = MapSize(120, 120)
        val north = MapRenderer(StripeTiles(flat = true)).render(size, MapRenderer.Frame(TestRoute.A, 17), TestRoute.route.line, TestRoute.A)
        assertEquals(15, north[60, 60]) // the marker
        assertEquals(15, north[60, 40]) // Rue A runs north: up
        assertEquals(0, north[40, 60])

        // Heading east (east up): north, where Rue A goes, is to the left.
        val east = MapRenderer(StripeTiles(flat = true)).render(size, MapRenderer.Frame(TestRoute.A, 17, rotationDeg = 90.0), TestRoute.route.line, TestRoute.A)
        assertEquals(15, east[40, 60])
        assertEquals(0, east[60, 40])
    }

    @Test
    fun missingTilesAreDrawnDark() = runTest {
        val img = MapRenderer(StripeTiles(failing = true)).render(MapSize(64, 64), MapRenderer.Frame(TestRoute.A, 17), null, null)
        assertTrue(img.levels.all { it.toInt() == 0 })
    }

    @Test
    fun ditheringKeepsTheAverageGray() {
        val img = Dither.toGray4(32, 32, IntArray(32 * 32) { 128 })
        val mean = img.levels.sumOf { it.toInt() } / (32.0 * 32)
        assertTrue(mean in 7.0..8.1, "mean $mean")
        assertEquals(setOf(0, 15), Dither.toGray4(2, 1, intArrayOf(0, 255)).levels.map { it.toInt() }.toSet())
    }

    @Test
    fun theMiniMapIsPushedWhenTheUserMovedAndNotMoreOftenThanTheInterval() = runTest {
        val port = FakeNavigationPort()
        val painter = MapPainter(StripeTiles(), port, testScheduler.timeSource, zoom = 17, miniMap = true, overviewMap = true, rotateOnPhone = false)
        val line = TestRoute.route.line
        val oneMetreOn = LatLon(48.00001, 2.0)

        painter.update(MapView(line, TestRoute.A, 0.0))
        painter.update(MapView(line, TestRoute.B, 0.0)) // moved, but too soon
        testScheduler.advanceTimeBy(6.seconds)
        painter.update(MapView(line, oneMetreOn, 5.0)) // neither moved nor turned enough
        painter.update(MapView(line, oneMetreOn, 90.0)) // turned

        assertEquals(1, port.overviews.size)
        assertEquals(400, port.overviews.single().width)
        assertEquals(listOf(0, 90), port.miniMaps.map { it.second })
    }
}
